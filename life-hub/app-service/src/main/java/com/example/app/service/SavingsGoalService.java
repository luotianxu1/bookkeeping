package com.example.app.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.app.dto.SavingsGoalRequest;
import com.example.app.dto.SavingsGoalResponse;
import com.example.app.dto.SavingsGoalEntryRequest;
import com.example.app.dto.SavingsGoalEntryResponse;
import com.example.app.entity.SavingsGoalEntity;
import com.example.app.entity.SavingsGoalEntryEntity;
import com.example.app.mapper.AccountMapper;
import com.example.app.mapper.SavingsGoalMapper;
import com.example.app.mapper.SavingsGoalEntryMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Collectors;

/** 储蓄目标为纯记录：不关联现金账户、不占用账户预留，仅通过存取记录跟踪进度。 */
@Service
public class SavingsGoalService {
    private static final String DEFAULT_CURRENCY_CODE = "CNY";
    private final SavingsGoalMapper goals;
    private final SavingsGoalEntryMapper entries;
    private final AccountMapper accounts;
    private final AccountingIdempotencyService idempotency;
    private final Clock clock;

    @Autowired
    public SavingsGoalService(SavingsGoalMapper goals, SavingsGoalEntryMapper entries, AccountMapper accounts, AccountingIdempotencyService idempotency) {
        this(goals, entries, accounts, idempotency, Clock.system(ZoneId.of("Asia/Shanghai")));
    }

    SavingsGoalService(SavingsGoalMapper goals, SavingsGoalEntryMapper entries, AccountMapper accounts, AccountingIdempotencyService idempotency, Clock clock) {
        this.goals = goals; this.entries = entries; this.accounts = accounts; this.idempotency = idempotency; this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<SavingsGoalResponse> list(long userId) {
        var rows = goals.selectList(new LambdaQueryWrapper<SavingsGoalEntity>()
            .eq(SavingsGoalEntity::getUserId, userId).orderByDesc(SavingsGoalEntity::getId));
        if (rows.isEmpty()) return List.of();
        var balances = entries.balances(userId).stream()
            .collect(Collectors.toMap(SavingsGoalEntryMapper.Balance::goalId, SavingsGoalEntryMapper.Balance::amount));
        LocalDate today = LocalDate.now(clock);
        return rows.stream().map(goal -> response(goal, today, balances.getOrDefault(goal.getId(), BigDecimal.ZERO))).toList();
    }

    @Transactional
    public SavingsGoalResponse create(long userId, SavingsGoalRequest request) {
        // 幂等请求并发去重依赖用户账务锁串行化。
        accounts.lockUserForWrite(userId);
        validate(request);
        return idempotency.execute(userId, "savings-goal", request.requestId(), request, SavingsGoalResponse.class, () -> {
            var goal = new SavingsGoalEntity();
            goal.setUserId(userId);
            fill(goal, request);
            goals.insert(goal);
            return response(goal, LocalDate.now(clock), BigDecimal.ZERO);
        });
    }

    @Transactional
    public SavingsGoalResponse update(long userId, long id, SavingsGoalRequest request) {
        validate(request);
        var goal = requireGoal(userId, id);
        fill(goal, request);
        goals.updateById(goal);
        return response(goal, LocalDate.now(clock), entries.savedAmount(id));
    }

    @Transactional
    public void delete(long userId, long id) {
        requireGoal(userId, id);
        entries.delete(new LambdaQueryWrapper<SavingsGoalEntryEntity>().eq(SavingsGoalEntryEntity::getGoalId, id));
        goals.deleteById(id);
    }

    public SavingsGoalEntryResponse.Page entries(long userId, long id, Long beforeId) {
        requireGoal(userId, id);
        if (beforeId != null && beforeId <= 0) throw new IllegalArgumentException("记录游标无效");
        var rows = entries.selectList(new LambdaQueryWrapper<SavingsGoalEntryEntity>()
            .eq(SavingsGoalEntryEntity::getGoalId, id).lt(beforeId != null, SavingsGoalEntryEntity::getId, beforeId)
            .orderByDesc(SavingsGoalEntryEntity::getId).last("LIMIT 51"));
        var page = rows.stream().limit(50).map(this::entryResponse).toList();
        return new SavingsGoalEntryResponse.Page(page, rows.size() > 50 ? page.get(49).id() : null);
    }

    private record EntryCommand(long goalId, SavingsGoalEntryRequest entry) {}

    @Transactional
    public SavingsGoalEntryResponse addEntry(long userId, long id, SavingsGoalEntryRequest request) {
        accounts.lockUserForWrite(userId);
        var goal = requireGoal(userId, id);
        validateEntry(request);
        return idempotency.execute(userId, "savings-goal-entry", request.requestId(), new EntryCommand(id, request),
            SavingsGoalEntryResponse.class, () -> {
                BigDecimal saved = entries.savedAmount(id);
                if ("withdrawal".equals(request.type()) && request.amount().compareTo(saved) > 0)
                    throw new IllegalArgumentException("取出金额不能超过该目标已存金额");
                if ("deposit".equals(request.type()) && saved.add(request.amount()).compareTo(new BigDecimal("9999999999999999.99")) > 0)
                    throw new IllegalArgumentException("该目标已存金额超出可记录范围");
                var entry = new SavingsGoalEntryEntity();
                entry.setGoalId(id); entry.setType(request.type()); entry.setAmount(request.amount());
                entry.setOccurredOn(request.occurredOn()); entry.setCreatedAt(LocalDateTime.now(clock));
                entry.setRemark(request.remark() == null || request.remark().isBlank() ? null : request.remark().trim());
                entries.insert(entry);
                return entryResponse(entry);
            });
    }

    private void validateEntry(SavingsGoalEntryRequest request) {
        if (!"deposit".equals(request.type()) && !"withdrawal".equals(request.type()))
            throw new IllegalArgumentException("请选择存入或取出");
        var amount = request.amount();
        if (amount == null || amount.signum() <= 0 || amount.scale() > 2 || amount.precision() - amount.scale() > 16)
            throw new IllegalArgumentException("请输入大于0且最多两位小数的金额");
        if (request.occurredOn() == null || request.occurredOn().getYear() < 1000 || request.occurredOn().isAfter(LocalDate.now(clock)))
            throw new IllegalArgumentException("请选择不晚于今天的有效日期");
        if (request.remark() != null && request.remark().length() > 500) throw new IllegalArgumentException("备注最多500字");
    }

    private SavingsGoalEntryResponse entryResponse(SavingsGoalEntryEntity entry) {
        return new SavingsGoalEntryResponse(entry.getId(), entry.getGoalId(), entry.getType(), entry.getAmount(),
            entry.getOccurredOn(), entry.getRemark(), entry.getCreatedAt(), entry.getTransactionId());
    }

    private SavingsGoalEntity requireGoal(long userId, long id) {
        var goal = goals.selectById(id);
        if (goal == null || !Objects.equals(goal.getUserId(), userId)) throw new IllegalArgumentException("储蓄目标不存在");
        return goal;
    }

    private void validate(SavingsGoalRequest request) {
        if (request.name() == null || request.name().isBlank() || request.name().trim().length() > 80)
            throw new IllegalArgumentException("请输入不超过80字的目标名称");
        var amount = request.targetAmount();
        if (amount == null || amount.signum() <= 0 || amount.scale() > 2 || amount.precision() - amount.scale() > 16)
            throw new IllegalArgumentException("请输入大于0且最多两位小数的目标金额");
        if (request.targetDate() != null && (request.targetDate().getYear() < 1000 || request.targetDate().getYear() > 9999))
            throw new IllegalArgumentException("截止日期无效");
        if (request.remark() != null && request.remark().length() > 500) throw new IllegalArgumentException("备注最多500字");
    }

    private void fill(SavingsGoalEntity goal, SavingsGoalRequest request) {
        goal.setName(request.name().trim());
        if (goal.getCurrencyCode() == null) goal.setCurrencyCode(DEFAULT_CURRENCY_CODE);
        goal.setTargetAmount(request.targetAmount()); goal.setTargetDate(request.targetDate());
        goal.setRemark(request.remark() == null || request.remark().isBlank() ? null : request.remark().trim());
        goal.setUpdatedAt(LocalDateTime.now(clock));
        if (goal.getCreatedAt() == null) goal.setCreatedAt(goal.getUpdatedAt());
    }

    private SavingsGoalResponse response(SavingsGoalEntity goal, LocalDate today, BigDecimal current) {
        BigDecimal remaining = goal.getTargetAmount().subtract(current).max(BigDecimal.ZERO);
        BigDecimal percent = current.multiply(BigDecimal.valueOf(100)).divide(goal.getTargetAmount(), 2, RoundingMode.DOWN)
            .max(BigDecimal.ZERO).min(BigDecimal.valueOf(100));
        String status = remaining.signum() == 0 ? "completed"
            : goal.getTargetDate() != null && goal.getTargetDate().isBefore(today) ? "overdue" : "saving";
        Integer months = goal.getTargetDate() == null || goal.getTargetDate().isBefore(today) ? null
            : (int) ChronoUnit.MONTHS.between(YearMonth.from(today), YearMonth.from(goal.getTargetDate())) + 1;
        BigDecimal monthly = months == null ? null : remaining.divide(BigDecimal.valueOf(months), 2, RoundingMode.UP);
        return new SavingsGoalResponse(goal.getId(), goal.getName(), goal.getCurrencyCode(), goal.getTargetAmount(),
            goal.getTargetDate(), goal.getRemark(), current, remaining, percent, status, months, monthly, today);
    }
}
