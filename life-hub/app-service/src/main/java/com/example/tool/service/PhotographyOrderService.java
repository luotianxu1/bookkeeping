package com.example.tool.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.example.common.security.FamilyScopeChecker;
import com.example.common.security.SecurityUtils;
import com.example.tool.client.FinanceClient;
import com.example.tool.dto.PhotographyOrderCollectFinalRequest;
import com.example.tool.dto.PhotographyOrderCostItemResponse;
import com.example.tool.dto.PhotographyOrderOverviewBucketResponse;
import com.example.tool.dto.PhotographyOrderOverviewResponse;
import com.example.tool.dto.PhotographyOrderOverviewSummaryResponse;
import com.example.tool.dto.PhotographyOrderOverviewTrendPointResponse;
import com.example.tool.dto.PhotographyOrderOverviewTypeStatResponse;
import com.example.tool.dto.PhotographyOrderRequest;
import com.example.tool.dto.PhotographyOrderResponse;
import com.example.tool.entity.PhotographyOrderEntity;
import com.example.tool.mapper.PhotographyOrderMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.format.TextStyle;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Service
public class PhotographyOrderService {

    private static final String STATUS_PENDING = "pending";
    private static final String STATUS_SHOT = "shot";
    private static final String STATUS_CANCELLED = "cancelled";
    private static final String STATUS_ALL = "all";
    private static final String OVERVIEW_VIEW_CALENDAR = "calendar";
    private static final String OVERVIEW_VIEW_MONTH = "month";
    private static final String OVERVIEW_VIEW_YEAR = "year";
    private static final DateTimeFormatter NO_TIME_FORMATTER = DateTimeFormatter.ofPattern("yyyyMMddHHmmssSSS");
    private static final Set<String> ORDER_TYPES = Set.of(
        "first_birthday",
        "hundred_days",
        "engagement",
        "thanks_banquet",
        "wedding",
        "marriage_registration",
        "graduation",
        "interactive_camera"
    );

    private final PhotographyOrderMapper photographyOrderMapper;
    private final FinanceClient financeClient;
    private final CalendarService calendarService;
    private final FamilyScopeChecker familyScopeChecker;

    public PhotographyOrderService(
        PhotographyOrderMapper photographyOrderMapper,
        FinanceClient financeClient,
        CalendarService calendarService,
        FamilyScopeChecker familyScopeChecker
    ) {
        this.photographyOrderMapper = photographyOrderMapper;
        this.financeClient = financeClient;
        this.calendarService = calendarService;
        this.familyScopeChecker = familyScopeChecker;
    }

    public List<PhotographyOrderResponse> list(Long userId, String status, String keyword, String shootDate) {
        LocalDate shootDateParsed = parseLocalDate(shootDate, null);
        LambdaQueryWrapper<PhotographyOrderEntity> wrapper = new LambdaQueryWrapper<PhotographyOrderEntity>()
            .eq(userId != null, PhotographyOrderEntity::getUserId, userId)
            .eq(shouldFilterStatus(status), PhotographyOrderEntity::getStatus, normalizeStatus(status))
            .ge(shootDateParsed != null, PhotographyOrderEntity::getShootAt, shootDateParsed == null ? null : shootDateParsed.atStartOfDay())
            .lt(shootDateParsed != null, PhotographyOrderEntity::getShootAt, shootDateParsed == null ? null : shootDateParsed.plusDays(1).atStartOfDay())
            .and(StringUtils.hasText(keyword), query -> query
                .like(PhotographyOrderEntity::getContactInfo, keyword.trim())
                .or()
                .like(PhotographyOrderEntity::getAddress, keyword.trim())
                .or()
                .like(PhotographyOrderEntity::getRemark, keyword.trim()))
            .orderByAsc(PhotographyOrderEntity::getShootAt)
            .orderByAsc(PhotographyOrderEntity::getSortOrder)
            .orderByDesc(PhotographyOrderEntity::getId);

        return toResponses(photographyOrderMapper.selectList(wrapper));
    }

    public Optional<PhotographyOrderResponse> getById(Long id) {
        PhotographyOrderEntity entity = photographyOrderMapper.selectById(id);
        if (entity == null) {
            return Optional.empty();
        }
        familyScopeChecker.requireReadable(
            SecurityUtils.requireCurrentUserId(), entity.getUserId(), "订单不存在");
        return toResponses(List.of(entity)).stream().findFirst();
    }

    public PhotographyOrderOverviewResponse overview(Long userId, String view, String anchor, String selectedDate) {
        if (userId == null) {
            throw new IllegalArgumentException("用户不能为空");
        }

        List<PhotographyOrderEntity> entities = photographyOrderMapper.selectList(new LambdaQueryWrapper<PhotographyOrderEntity>()
            .eq(PhotographyOrderEntity::getUserId, userId)
            .orderByAsc(PhotographyOrderEntity::getShootAt)
            .orderByAsc(PhotographyOrderEntity::getSortOrder)
            .orderByDesc(PhotographyOrderEntity::getId));

        String normalizedView = normalizeOverviewView(view);
        LocalDateTime[] range = resolveOverviewRange(normalizedView, anchor);
        List<com.example.app.service.PhotographyAccountingService.PhotographyCostView> costs =
            financeClient.listPhotographyCosts(userId, range[0], range[1]);
        Map<String, BigDecimal> costByKey = buildCostByKey(costs, normalizedView);
        BigDecimal totalCost = costs.stream()
            .map(com.example.app.service.PhotographyAccountingService.PhotographyCostView::amount)
            .filter(amount -> amount != null)
            .reduce(BigDecimal.ZERO, BigDecimal::add)
            .setScale(2, RoundingMode.HALF_UP);
        BigDecimal unlinkedCost = costs.stream()
            .filter(cost -> cost.orderId() == null)
            .map(com.example.app.service.PhotographyAccountingService.PhotographyCostView::amount)
            .filter(amount -> amount != null)
            .reduce(BigDecimal.ZERO, BigDecimal::add)
            .setScale(2, RoundingMode.HALF_UP);

        return switch (normalizedView) {
            case OVERVIEW_VIEW_YEAR -> buildYearOverview(entities, costByKey, totalCost, unlinkedCost);
            case OVERVIEW_VIEW_MONTH -> buildMonthOverview(entities, anchor, costByKey, totalCost, unlinkedCost);
            default -> buildCalendarOverview(entities, anchor, selectedDate, costByKey, totalCost, unlinkedCost);
        };
    }

    @Transactional
    public PhotographyOrderResponse create(PhotographyOrderRequest request) {
        financeClient.lockUserForWrite(request.getUserId());
        String orderType = normalizeOrderType(request.getOrderType());
        BigDecimal totalAmount = normalizeAmount(request.getTotalAmount(), "总金额");
        BigDecimal depositAmount = normalizeAmount(request.getDepositAmount(), "订金");
        BigDecimal finalAmount = normalizeAmount(request.getFinalAmount(), "尾款");
        validateAmountRelation(totalAmount, depositAmount, finalAmount);

        PhotographyOrderEntity entity = new PhotographyOrderEntity();
        entity.setOrderNo(generateOrderNo());
        entity.setUserId(request.getUserId());
        entity.setCustomerName(buildOrderDisplayName(orderType));
        entity.setContactInfo(trimNullable(request.getContactInfo()));
        entity.setOrderType(orderType);
        entity.setShootAt(request.getShootAt());
        entity.setStatus(STATUS_PENDING);
        entity.setTotalAmount(totalAmount);
        entity.setDepositAmount(depositAmount);
        entity.setFinalAmount(finalAmount);
        entity.setAddress(trimNullable(request.getAddress()));
        entity.setRemark(trimNullable(request.getRemark()));
        entity.setSortOrder(request.getSortOrder() == null ? 0 : request.getSortOrder());

        if (depositAmount.compareTo(BigDecimal.ZERO) > 0) {
            FinanceClient.CashAccountView depositAccount = requireCashAccount(request.getUserId(), request.getDepositAccountId());
            LocalDateTime depositReceivedAt = LocalDateTime.now();
            Long depositTransactionId = financeClient.createPhotographyIncome(
                request.getUserId(),
                depositAccount.id(),
                depositAmount,
                depositReceivedAt,
                buildTransactionTitle(orderType, "订金"),
                buildTransactionRemark(orderType, entity.getAddress(), entity.getRemark())
            );
            entity.setDepositAccountId(depositAccount.id());
            entity.setDepositTransactionId(depositTransactionId);
            entity.setDepositReceivedAt(depositReceivedAt);
        }

        photographyOrderMapper.insert(entity);
        return toResponses(List.of(photographyOrderMapper.selectById(entity.getId()))).get(0);
    }

    @Transactional
    public Optional<PhotographyOrderResponse> update(Long id, PhotographyOrderRequest request) {
        financeClient.lockUserForWrite(request.getUserId());
        PhotographyOrderEntity entity = photographyOrderMapper.selectById(id);
        if (entity == null || !request.getUserId().equals(entity.getUserId())) {
            return Optional.empty();
        }

        String orderType = normalizeOrderType(request.getOrderType());
        BigDecimal totalAmount = normalizeAmount(request.getTotalAmount(), "总金额");
        BigDecimal depositAmount = normalizeAmount(request.getDepositAmount(), "订金");
        BigDecimal finalAmount = normalizeAmount(request.getFinalAmount(), "尾款");
        validateAmountRelation(totalAmount, depositAmount, finalAmount);

        boolean depositRecorded = entity.getDepositTransactionId() != null || entity.getDepositReceivedAt() != null;
        if (depositRecorded) {
            if (entity.getDepositAmount().compareTo(depositAmount) != 0
                || !Objects.equals(entity.getDepositAccountId(), request.getDepositAccountId())) {
                throw new IllegalArgumentException("已入账订金不可修改");
            }
        } else if (depositAmount.compareTo(BigDecimal.ZERO) > 0) {
            FinanceClient.CashAccountView depositAccount = requireCashAccount(request.getUserId(), request.getDepositAccountId());
            LocalDateTime depositReceivedAt = LocalDateTime.now();
            Long depositTransactionId = financeClient.createPhotographyIncome(
                request.getUserId(),
                depositAccount.id(),
                depositAmount,
                depositReceivedAt,
                buildTransactionTitle(orderType, "订金"),
                buildTransactionRemark(orderType, request.getAddress(), request.getRemark())
            );
            entity.setDepositAmount(depositAmount);
            entity.setDepositAccountId(depositAccount.id());
            entity.setDepositTransactionId(depositTransactionId);
            entity.setDepositReceivedAt(depositReceivedAt);
        } else {
            entity.setDepositAmount(BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP));
            entity.setDepositAccountId(null);
            entity.setDepositTransactionId(null);
            entity.setDepositReceivedAt(null);
        }

        boolean finalRecorded = entity.getFinalTransactionId() != null || entity.getFinalReceivedAt() != null;
        if (finalRecorded && entity.getFinalAmount().compareTo(finalAmount) != 0) {
            throw new IllegalArgumentException("已入账尾款不可修改");
        }

        entity.setCustomerName(buildOrderDisplayName(orderType));
        entity.setContactInfo(trimNullable(request.getContactInfo()));
        entity.setOrderType(orderType);
        entity.setShootAt(request.getShootAt());
        entity.setTotalAmount(totalAmount);
        if (!depositRecorded) {
            entity.setDepositAmount(depositAmount);
        }
        entity.setFinalAmount(finalAmount);
        entity.setAddress(trimNullable(request.getAddress()));
        entity.setRemark(trimNullable(request.getRemark()));
        if (request.getSortOrder() != null) {
            entity.setSortOrder(request.getSortOrder());
        }

        photographyOrderMapper.updateById(entity);
        return toResponses(List.of(photographyOrderMapper.selectById(entity.getId()))).stream().findFirst();
    }

    @Transactional
    public PhotographyOrderResponse collectFinal(Long id, PhotographyOrderCollectFinalRequest request) {
        financeClient.lockUserForWrite(request.getUserId());
        PhotographyOrderEntity entity = requireOrder(id, request.getUserId());
        if (STATUS_CANCELLED.equals(entity.getStatus())) {
            throw new IllegalArgumentException("该订单已取消拍摄");
        }
        if (entity.getFinalTransactionId() != null || entity.getFinalReceivedAt() != null) {
            throw new IllegalArgumentException("该订单尾款已收取");
        }

        if (STATUS_SHOT.equals(entity.getStatus())) {
            throw new IllegalArgumentException("该订单已完成拍摄");
        }

        BigDecimal finalAmount = entity.getFinalAmount() == null
            ? BigDecimal.ZERO
            : entity.getFinalAmount().setScale(2, RoundingMode.HALF_UP);

        if (finalAmount.compareTo(BigDecimal.ZERO) > 0) {
            FinanceClient.CashAccountView finalAccount = requireCashAccount(request.getUserId(), request.getFinalAccountId());
            LocalDateTime occurredAt = request.getOccurredAt() == null ? LocalDateTime.now() : request.getOccurredAt();
            Long finalTransactionId = financeClient.createPhotographyIncome(
                request.getUserId(),
                finalAccount.id(),
                finalAmount,
                occurredAt,
                buildTransactionTitle(entity.getOrderType(), "尾款"),
                buildTransactionRemark(entity.getOrderType(), entity.getAddress(), entity.getRemark())
            );
            entity.setFinalAccountId(finalAccount.id());
            entity.setFinalTransactionId(finalTransactionId);
            entity.setFinalReceivedAt(occurredAt);
        } else {
            entity.setFinalReceivedAt(request.getOccurredAt() == null ? LocalDateTime.now() : request.getOccurredAt());
        }

        entity.setStatus(STATUS_SHOT);
        photographyOrderMapper.updateById(entity);
        return toResponses(List.of(photographyOrderMapper.selectById(entity.getId()))).get(0);
    }

    @Transactional
    public PhotographyOrderResponse cancel(Long id, Long userId) {
        financeClient.lockUserForWrite(userId);
        PhotographyOrderEntity entity = requireOrder(id, userId);
        if (STATUS_CANCELLED.equals(entity.getStatus())) {
            throw new IllegalArgumentException("该订单已取消拍摄");
        }

        rollbackLinkedTransaction(entity.getFinalTransactionId(), userId);
        photographyOrderMapper.update(null, new UpdateWrapper<PhotographyOrderEntity>()
            .eq("id", entity.getId())
            .set("status", STATUS_CANCELLED)
            .set("final_account_id", null)
            .set("final_transaction_id", null)
            .set("final_received_at", null));
        return toResponses(List.of(photographyOrderMapper.selectById(entity.getId()))).get(0);
    }

    @Transactional
    public boolean delete(Long id, Long userId) {
        financeClient.lockUserForWrite(userId);
        PhotographyOrderEntity entity = photographyOrderMapper.selectById(id);
        if (entity == null || !userId.equals(entity.getUserId())) {
            return false;
        }

        rollbackLinkedTransaction(entity.getFinalTransactionId(), userId);
        rollbackLinkedTransaction(entity.getDepositTransactionId(), userId);
        // 成本流水不回滚（用户自记支出），仅解除与该订单的关联，保留为未关联摄影支出
        financeClient.clearOrderLinks(userId, entity.getId());
        photographyOrderMapper.deleteById(id);
        return true;
    }

    private boolean shouldFilterStatus(String status) {
        return StringUtils.hasText(status) && !STATUS_ALL.equalsIgnoreCase(status.trim());
    }

    private String normalizeOverviewView(String view) {
        if (!StringUtils.hasText(view)) {
            return OVERVIEW_VIEW_CALENDAR;
        }
        String normalized = view.trim().toLowerCase(Locale.ROOT);
        if (!OVERVIEW_VIEW_CALENDAR.equals(normalized)
            && !OVERVIEW_VIEW_MONTH.equals(normalized)
            && !OVERVIEW_VIEW_YEAR.equals(normalized)) {
            throw new IllegalArgumentException("总览视图不支持");
        }
        return normalized;
    }

    private LocalDateTime[] resolveOverviewRange(String view, String anchor) {
        if (OVERVIEW_VIEW_MONTH.equals(view)) {
            int year = parseYear(anchor, LocalDate.now().getYear());
            return new LocalDateTime[]{
                LocalDate.of(year, 1, 1).atStartOfDay(),
                LocalDate.of(year + 1, 1, 1).atStartOfDay()
            };
        }
        if (OVERVIEW_VIEW_YEAR.equals(view)) {
            // 总览为全量年份概览：成本取全部历史数据，与"有数据的年份"口径一致
            int currentYear = LocalDate.now().getYear();
            return new LocalDateTime[]{
                LocalDate.of(2000, 1, 1).atStartOfDay(),
                LocalDate.of(currentYear + 1, 1, 1).atStartOfDay()
            };
        }
        YearMonth month = parseYearMonth(anchor, YearMonth.now());
        return new LocalDateTime[]{
            month.atDay(1).atStartOfDay(),
            month.plusMonths(1).atDay(1).atStartOfDay()
        };
    }

    private Map<String, BigDecimal> buildCostByKey(
        List<com.example.app.service.PhotographyAccountingService.PhotographyCostView> costs,
        String view
    ) {
        // 聚合全部摄影成本（含未关联订单的支出），参与净利润计算
        return costsByView(costs.stream(), view);
    }

    private static BigDecimal costAmount(
        com.example.app.service.PhotographyAccountingService.PhotographyCostView cost
    ) {
        return cost.amount() == null ? BigDecimal.ZERO : cost.amount();
    }

    private Map<String, BigDecimal> costsByView(
        java.util.stream.Stream<com.example.app.service.PhotographyAccountingService.PhotographyCostView> costs,
        String view
    ) {
        if (OVERVIEW_VIEW_MONTH.equals(view)) {
            return costs
                .filter(cost -> cost.occurredAt() != null)
                .collect(Collectors.toMap(
                    cost -> YearMonth.from(cost.occurredAt()).toString(),
                    PhotographyOrderService::costAmount,
                    BigDecimal::add));
        }
        if (OVERVIEW_VIEW_YEAR.equals(view)) {
            return costs
                .filter(cost -> cost.occurredAt() != null)
                .collect(Collectors.toMap(
                    cost -> String.valueOf(cost.occurredAt().getYear()),
                    PhotographyOrderService::costAmount,
                    BigDecimal::add));
        }
        return costs
            .filter(cost -> cost.occurredAt() != null)
            .collect(Collectors.toMap(
                cost -> cost.occurredAt().toLocalDate().toString(),
                PhotographyOrderService::costAmount,
                BigDecimal::add));
    }

    /** 订单口径收入：非取消订单订金+尾款全额 + 已取消订单已收订金（与到账状态无关） */
    private BigDecimal orderBasisIncome(List<PhotographyOrderEntity> entities) {
        List<PhotographyOrderEntity> activeEntities = activeOrders(entities);
        List<PhotographyOrderEntity> cancelledEntities = entities.stream()
            .filter(entity -> STATUS_CANCELLED.equals(entity.getStatus()))
            .toList();
        return sumAmount(activeEntities, PhotographyOrderEntity::getDepositAmount)
            .add(sumAmount(activeEntities, PhotographyOrderEntity::getFinalAmount))
            .add(sumReceivedDeposit(cancelledEntities))
            .setScale(2, RoundingMode.HALF_UP);
    }

    private String normalizeStatus(String status) {
        if (!StringUtils.hasText(status)) {
            return null;
        }
        String normalized = status.trim().toLowerCase();
        if (!STATUS_ALL.equals(normalized)
            && !STATUS_PENDING.equals(normalized)
            && !STATUS_SHOT.equals(normalized)
            && !STATUS_CANCELLED.equals(normalized)) {
            throw new IllegalArgumentException("订单状态不正确");
        }
        return normalized;
    }

    private String normalizeOrderType(String orderType) {
        if (!StringUtils.hasText(orderType)) {
            throw new IllegalArgumentException("订单类型不能为空");
        }
        String normalized = orderType.trim();
        if (!ORDER_TYPES.contains(normalized)) {
            throw new IllegalArgumentException("订单类型不支持");
        }
        return normalized;
    }

    private BigDecimal normalizeAmount(BigDecimal amount, String fieldName) {
        if (amount == null) {
            throw new IllegalArgumentException(fieldName + "不能为空");
        }
        BigDecimal normalized = amount.setScale(2, RoundingMode.HALF_UP);
        if (normalized.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException(fieldName + "不能小于0");
        }
        return normalized;
    }

    private void validateAmountRelation(BigDecimal totalAmount, BigDecimal depositAmount, BigDecimal finalAmount) {
        if (totalAmount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("总金额必须大于0");
        }
        if (depositAmount.add(finalAmount).compareTo(totalAmount) != 0) {
            throw new IllegalArgumentException("订金与尾款之和必须等于总金额");
        }
    }

    private PhotographyOrderEntity requireOrder(Long id, Long userId) {
        PhotographyOrderEntity entity = photographyOrderMapper.selectById(id);
        if (entity == null || !userId.equals(entity.getUserId())) {
            throw new IllegalArgumentException("摄影订单不存在");
        }
        return entity;
    }

    private FinanceClient.CashAccountView requireCashAccount(Long userId, Long accountId) {
        if (accountId == null) {
            throw new IllegalArgumentException("请选择现金账户");
        }
        // 归属/类型/状态校验由资金门面 FinanceClient 完成（账户表归 finance 域所有）
        return financeClient.requireCashAccount(userId, accountId);
    }

    private void rollbackLinkedTransaction(Long transactionId, Long userId) {
        if (transactionId == null) {
            return;
        }
        // 作废关联流水并原子扣回余额，逻辑在资金门面 FinanceClient 完成
        financeClient.voidPhotographyIncome(transactionId, userId);
    }

    private String buildTransactionTitle(String orderType, String suffix) {
        return "摄影" + suffix + " - " + buildOrderDisplayName(orderType);
    }

    private String buildOrderDisplayName(String orderType) {
        return toOrderTypeLabel(orderType) + "订单";
    }

    private String buildTransactionRemark(String orderType, String address, String remark) {
        StringBuilder builder = new StringBuilder();
        builder.append("订单类型：").append(toOrderTypeLabel(orderType));
        if (StringUtils.hasText(address)) {
            builder.append("；地址：").append(address.trim());
        }
        if (StringUtils.hasText(remark)) {
            builder.append("；备注：").append(remark.trim());
        }
        return builder.toString();
    }

    private String toOrderTypeLabel(String orderType) {
        return switch (orderType) {
            case "first_birthday" -> "周岁";
            case "hundred_days" -> "百天";
            case "engagement" -> "订婚";
            case "thanks_banquet" -> "答谢宴";
            case "wedding" -> "婚礼";
            case "marriage_registration" -> "领证";
            case "graduation" -> "毕业照";
            case "interactive_camera" -> "互动相机";
            default -> orderType;
        };
    }

    private String generateOrderNo() {
        return "PHOTO" + LocalDateTime.now().format(NO_TIME_FORMATTER)
            + UUID.randomUUID().toString().replace("-", "").substring(0, 4).toUpperCase();
    }

    private String trimNullable(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }

    private PhotographyOrderOverviewResponse buildCalendarOverview(
        List<PhotographyOrderEntity> entities,
        String anchor,
        String selectedDate,
        Map<String, BigDecimal> costByKey,
        BigDecimal totalCost,
        BigDecimal unlinkedCost
    ) {
        YearMonth month = parseYearMonth(anchor, YearMonth.now());
        LocalDate targetDate = parseLocalDate(selectedDate, null);
        if (targetDate != null && !YearMonth.from(targetDate).equals(month)) {
            targetDate = null;
        }
        final LocalDate selectedTargetDate = targetDate;

        List<PhotographyOrderEntity> monthOrders = entities.stream()
            .filter(entity -> isInMonth(entity, month))
            .toList();
        List<PhotographyOrderEntity> periodOrders = selectedTargetDate == null
            ? List.of()
            : monthOrders.stream()
                .filter(entity -> isInDate(entity, selectedTargetDate))
                .toList();

        PhotographyOrderOverviewResponse response = new PhotographyOrderOverviewResponse();
        response.setView(OVERVIEW_VIEW_CALENDAR);
        response.setAnchor(month.toString());
        response.setSelectedValue(selectedTargetDate == null ? null : selectedTargetDate.toString());
        response.setTitle(month.getMonthValue() + "月订单总览");
        response.setSubtitle("点击有订单的日期查看当天订单");
        response.setSummary(buildSummary(monthOrders, totalCost, unlinkedCost));
        response.setTrendPoints(buildDailyTrendPoints(monthOrders, month, costByKey));
        response.setTypeStats(buildTypeStats(monthOrders));
        response.setBuckets(buildCalendarBuckets(monthOrders, month, selectedTargetDate, calendarService.officialDayMarks(month.getYear()), costByKey));
        response.setOrders(toResponses(periodOrders));
        return response;
    }

    private PhotographyOrderOverviewResponse buildMonthOverview(
        List<PhotographyOrderEntity> entities,
        String anchor,
        Map<String, BigDecimal> costByKey,
        BigDecimal totalCost,
        BigDecimal unlinkedCost
    ) {
        int year = parseYear(anchor, LocalDate.now().getYear());
        List<PhotographyOrderEntity> periodOrders = entities.stream()
            .filter(entity -> entity.getShootAt() != null && entity.getShootAt().getYear() == year)
            .toList();

        PhotographyOrderOverviewResponse response = new PhotographyOrderOverviewResponse();
        response.setView(OVERVIEW_VIEW_MONTH);
        response.setAnchor(String.valueOf(year));
        response.setSelectedValue(String.valueOf(year));
        response.setTitle(year + "年月度总览");
        response.setSubtitle("查看全年 12 个月的档期分布与收入变化");
        response.setSummary(buildSummary(periodOrders, totalCost, unlinkedCost));
        response.setTrendPoints(buildYearTrendPoints(periodOrders, year, costByKey));
        response.setTypeStats(buildTypeStats(periodOrders));
        response.setBuckets(buildYearBuckets(periodOrders, year, costByKey));
        response.setOrders(toResponses(periodOrders));
        return response;
    }

    private PhotographyOrderOverviewResponse buildYearOverview(
        List<PhotographyOrderEntity> entities,
        Map<String, BigDecimal> costByKey,
        BigDecimal totalCost,
        BigDecimal unlinkedCost
    ) {
        // 总览展示"有数据的年份"：拍摄年份 + 成本发生年份，按升序排列；无数据时回退当年
        java.util.TreeSet<Integer> dataYears = new java.util.TreeSet<>();
        for (PhotographyOrderEntity entity : entities) {
            if (entity.getShootAt() != null) {
                dataYears.add(entity.getShootAt().getYear());
            }
        }
        for (String key : costByKey.keySet()) {
            try {
                dataYears.add(Integer.parseInt(key));
            } catch (NumberFormatException ignored) {
                // 非年份键（理论上不会出现）直接忽略
            }
        }
        if (dataYears.isEmpty()) {
            dataYears.add(LocalDate.now().getYear());
        }
        List<Integer> years = List.copyOf(dataYears);
        java.util.Set<Integer> yearSet = new java.util.HashSet<>(years);

        List<PhotographyOrderEntity> periodOrders = entities.stream()
            .filter(entity -> entity.getShootAt() != null && yearSet.contains(entity.getShootAt().getYear()))
            .toList();

        int startYear = years.get(0);
        int endYear = years.get(years.size() - 1);

        PhotographyOrderOverviewResponse response = new PhotographyOrderOverviewResponse();
        response.setView(OVERVIEW_VIEW_YEAR);
        response.setAnchor(String.valueOf(endYear));
        response.setSelectedValue(startYear + "-" + endYear);
        response.setTitle("年份概览");
        response.setSubtitle(startYear + " - " + endYear + " 的收入趋势与类型分布");
        response.setSummary(buildSummary(periodOrders, totalCost, unlinkedCost));
        response.setTrendPoints(buildDataYearTrendPoints(periodOrders, years, costByKey));
        response.setTypeStats(buildTypeStats(periodOrders));
        response.setBuckets(buildDataYearBuckets(periodOrders, years, costByKey));
        response.setOrders(toResponses(periodOrders));
        return response;
    }

    private PhotographyOrderOverviewSummaryResponse buildSummary(
        List<PhotographyOrderEntity> entities,
        BigDecimal totalCost,
        BigDecimal unlinkedCost
    ) {
        PhotographyOrderOverviewSummaryResponse response = new PhotographyOrderOverviewSummaryResponse();
        List<PhotographyOrderEntity> activeEntities = activeOrders(entities);
        BigDecimal totalContractAmount = sumAmount(activeEntities, PhotographyOrderEntity::getTotalAmount);
        BigDecimal totalDepositAmount = sumAmount(entities, PhotographyOrderEntity::getDepositAmount);
        BigDecimal totalFinalAmount = sumAmount(activeEntities, PhotographyOrderEntity::getFinalAmount);
        BigDecimal depositIncome = sumReceivedDeposit(entities);
        BigDecimal finalIncome = sumReceivedFinal(activeEntities);
        BigDecimal totalReceivedAmount = depositIncome.add(finalIncome).setScale(2, RoundingMode.HALF_UP);
        BigDecimal totalCostAmount = totalCost == null
            ? BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP)
            : totalCost.setScale(2, RoundingMode.HALF_UP);
        BigDecimal netProfit = totalReceivedAmount.subtract(totalCostAmount).setScale(2, RoundingMode.HALF_UP);
        BigDecimal pendingFinalAmount = sumPendingFinal(activeEntities);

        response.setTotalOrders(entities.size());
        response.setShotOrders((int) entities.stream().filter(entity -> STATUS_SHOT.equals(entity.getStatus())).count());
        response.setPendingOrders((int) entities.stream().filter(entity -> STATUS_PENDING.equals(entity.getStatus())).count());
        response.setTotalContractAmount(totalContractAmount);
        response.setTotalReceivedAmount(totalReceivedAmount);
        response.setTotalDepositAmount(totalDepositAmount);
        response.setTotalFinalAmount(totalFinalAmount);
        response.setDepositIncome(depositIncome);
        response.setFinalIncome(finalIncome);
        response.setTotalCostAmount(totalCostAmount);
        response.setUnlinkedCostAmount(unlinkedCost == null
            ? BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP)
            : unlinkedCost.setScale(2, RoundingMode.HALF_UP));
        response.setNetProfit(netProfit);
        // 订单口径：净利润 = 非取消订单订金+尾款 + 已取消订单已收订金 - 全部摄影成本（含未关联支出），与订单页顶部卡保持一致
        BigDecimal orderNetProfit = orderBasisIncome(entities).subtract(totalCostAmount).setScale(2, RoundingMode.HALF_UP);
        response.setLinkedCostAmount(totalCostAmount.subtract(
            unlinkedCost == null ? BigDecimal.ZERO : unlinkedCost).setScale(2, RoundingMode.HALF_UP));
        response.setOrderNetProfit(orderNetProfit);
        response.setPendingFinalAmount(pendingFinalAmount);
        response.setAverageContractAmount(activeEntities.isEmpty()
            ? BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP)
            : totalContractAmount.divide(BigDecimal.valueOf(activeEntities.size()), 2, RoundingMode.HALF_UP));
        return response;
    }

    private List<PhotographyOrderOverviewTrendPointResponse> buildDailyTrendPoints(
        List<PhotographyOrderEntity> entities,
        YearMonth month,
        Map<String, BigDecimal> costByKey
    ) {
        return month.atDay(1).datesUntil(month.plusMonths(1).atDay(1))
            .map(date -> buildTrendPoint(
                date.toString(),
                String.valueOf(date.getDayOfMonth()),
                entities.stream().filter(entity -> isInDate(entity, date)).toList(),
                costByKey
            ))
            .toList();
    }

    private List<PhotographyOrderOverviewTrendPointResponse> buildYearTrendPoints(
        List<PhotographyOrderEntity> entities,
        int year,
        Map<String, BigDecimal> costByKey
    ) {
        return Stream.iterate(YearMonth.of(year, 1), current -> current.plusMonths(1))
            .limit(12)
            .map(month -> buildTrendPoint(
                month.toString(),
                month.getMonthValue() + "月",
                entities.stream().filter(entity -> isInMonth(entity, month)).toList(),
                costByKey
            ))
            .toList();
    }

    private List<PhotographyOrderOverviewTrendPointResponse> buildDataYearTrendPoints(
        List<PhotographyOrderEntity> entities,
        List<Integer> years,
        Map<String, BigDecimal> costByKey
    ) {
        return years.stream()
            .map(year -> buildTrendPoint(
                String.valueOf(year),
                year + "年",
                entities.stream()
                    .filter(entity -> entity.getShootAt() != null && entity.getShootAt().getYear() == year)
                    .toList(),
                costByKey
            ))
            .toList();
    }

    private PhotographyOrderOverviewTrendPointResponse buildTrendPoint(
        String key,
        String label,
        List<PhotographyOrderEntity> entities,
        Map<String, BigDecimal> costByKey
    ) {
        PhotographyOrderOverviewTrendPointResponse response = new PhotographyOrderOverviewTrendPointResponse();
        List<PhotographyOrderEntity> activeEntities = activeOrders(entities);
        response.setKey(key);
        response.setLabel(label);
        response.setOrderCount(entities.size());
        response.setShotCount((int) entities.stream().filter(entity -> STATUS_SHOT.equals(entity.getStatus())).count());
        response.setPendingCount((int) entities.stream().filter(entity -> STATUS_PENDING.equals(entity.getStatus())).count());
        BigDecimal totalIncome = sumReceivedAmount(entities);
        BigDecimal costAmount = costByKey.getOrDefault(key, BigDecimal.ZERO);
        response.setTotalIncome(totalIncome);
        response.setContractAmount(sumAmount(activeEntities, PhotographyOrderEntity::getTotalAmount));
        response.setCostAmount(costAmount);
        // 订单口径净利润：非取消订单订金+尾款 + 已取消订单已收订金 - 全部摄影成本（含未关联），与顶部卡一致
        response.setNetProfit(orderBasisIncome(entities).subtract(costAmount).setScale(2, RoundingMode.HALF_UP));
        return response;
    }

    private List<PhotographyOrderOverviewTypeStatResponse> buildTypeStats(List<PhotographyOrderEntity> entities) {
        return ORDER_TYPES.stream()
            .map(orderType -> {
                List<PhotographyOrderEntity> typeOrders = entities.stream()
                    .filter(entity -> orderType.equals(entity.getOrderType()))
                    .toList();
                if (typeOrders.isEmpty()) {
                    return null;
                }
                PhotographyOrderOverviewTypeStatResponse response = new PhotographyOrderOverviewTypeStatResponse();
                response.setType(orderType);
                response.setLabel(toOrderTypeLabel(orderType));
                response.setOrderCount(typeOrders.size());
                response.setTotalIncome(sumReceivedAmount(typeOrders));
                response.setContractAmount(sumAmount(activeOrders(typeOrders), PhotographyOrderEntity::getTotalAmount));
                return response;
            })
            .filter(item -> item != null)
            .sorted(Comparator.comparing(PhotographyOrderOverviewTypeStatResponse::getOrderCount).reversed())
            .toList();
    }

    private List<PhotographyOrderOverviewBucketResponse> buildCalendarBuckets(
        List<PhotographyOrderEntity> entities,
        YearMonth month,
        LocalDate selectedDate,
        Map<LocalDate, CalendarService.CalendarDayMark> dayMarks,
        Map<String, BigDecimal> costByKey
    ) {
        LocalDate start = month.atDay(1).with(TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY));
        LocalDate end = month.atEndOfMonth().with(TemporalAdjusters.nextOrSame(java.time.DayOfWeek.SUNDAY));
        return start.datesUntil(end.plusDays(1))
            .map(date -> {
                CalendarService.CalendarDayMark dayMark = dayMarks.get(date);
                PhotographyOrderOverviewBucketResponse bucket = buildBucket(
                    date.toString(),
                    String.valueOf(date.getDayOfMonth()),
                    toWeekdayShortLabel(date),
                    entities.stream().filter(entity -> isInDate(entity, date)).toList(),
                    date.equals(selectedDate),
                    YearMonth.from(date).equals(month),
                    costByKey
                );
                bucket.setHolidayLabel(dayMark == null ? null : dayMark.holidayLabel());
                bucket.setWorkdayLabel(dayMark == null ? null : dayMark.workdayLabel());
                return bucket;
            })
            .toList();
    }

    private List<PhotographyOrderOverviewBucketResponse> buildMonthBuckets(
        List<PhotographyOrderEntity> entities,
        YearMonth month
    ) {
        return month.atDay(1).datesUntil(month.plusMonths(1).atDay(1))
            .map(date -> buildBucket(
                date.toString(),
                String.valueOf(date.getDayOfMonth()),
                toWeekdayShortLabel(date),
                entities.stream().filter(entity -> isInDate(entity, date)).toList(),
                false,
                true,
                Map.of()
            ))
            .toList();
    }

    private List<PhotographyOrderOverviewBucketResponse> buildYearBuckets(
        List<PhotographyOrderEntity> entities,
        int year,
        Map<String, BigDecimal> costByKey
    ) {
        return Stream.iterate(YearMonth.of(year, 1), current -> current.plusMonths(1))
            .limit(12)
            .map(month -> buildBucket(
                month.toString(),
                month.getMonthValue() + "月",
                month.getMonth().getDisplayName(TextStyle.SHORT, Locale.CHINA),
                entities.stream().filter(entity -> isInMonth(entity, month)).toList(),
                false,
                true,
                costByKey
            ))
            .toList();
    }

    private List<PhotographyOrderOverviewBucketResponse> buildDataYearBuckets(
        List<PhotographyOrderEntity> entities,
        List<Integer> years,
        Map<String, BigDecimal> costByKey
    ) {
        return years.stream()
            .map(year -> buildBucket(
                String.valueOf(year),
                year + "年",
                null,
                entities.stream()
                    .filter(entity -> entity.getShootAt() != null && entity.getShootAt().getYear() == year)
                    .toList(),
                false,
                true,
                costByKey
            ))
            .toList();
    }

    private PhotographyOrderOverviewBucketResponse buildBucket(
        String key,
        String label,
        String subLabel,
        List<PhotographyOrderEntity> entities,
        boolean selected,
        boolean currentScope,
        Map<String, BigDecimal> costByKey
    ) {
        PhotographyOrderOverviewBucketResponse response = new PhotographyOrderOverviewBucketResponse();
        List<PhotographyOrderEntity> activeEntities = activeOrders(entities);
        response.setKey(key);
        response.setLabel(label);
        response.setSubLabel(subLabel);
        response.setOrderCount(entities.size());
        response.setShotCount((int) entities.stream().filter(entity -> STATUS_SHOT.equals(entity.getStatus())).count());
        response.setPendingCount((int) entities.stream().filter(entity -> STATUS_PENDING.equals(entity.getStatus())).count());
        BigDecimal totalIncome = sumReceivedAmount(entities);
        BigDecimal costAmount = costByKey.getOrDefault(key, BigDecimal.ZERO);
        response.setTotalIncome(totalIncome);
        response.setContractAmount(sumAmount(activeEntities, PhotographyOrderEntity::getTotalAmount));
        response.setCostAmount(costAmount);
        // 订单口径净利润：非取消订单订金+尾款 + 已取消订单已收订金 - 全部摄影成本（含未关联），与顶部卡一致
        response.setNetProfit(orderBasisIncome(entities).subtract(costAmount).setScale(2, RoundingMode.HALF_UP));
        response.setSelected(selected);
        response.setCurrentScope(currentScope);
        return response;
    }

    private List<PhotographyOrderEntity> activeOrders(List<PhotographyOrderEntity> entities) {
        return entities.stream()
            .filter(entity -> !STATUS_CANCELLED.equals(entity.getStatus()))
            .toList();
    }

    private BigDecimal sumAmount(List<PhotographyOrderEntity> entities, Function<PhotographyOrderEntity, BigDecimal> getter) {
        return entities.stream()
            .map(getter)
            .filter(item -> item != null)
            .reduce(BigDecimal.ZERO, BigDecimal::add)
            .setScale(2, RoundingMode.HALF_UP);
    }

    private BigDecimal sumReceivedDeposit(List<PhotographyOrderEntity> entities) {
        return entities.stream()
            .filter(entity -> entity.getDepositReceivedAt() != null)
            .map(entity -> entity.getDepositAmount() == null ? BigDecimal.ZERO : entity.getDepositAmount())
            .reduce(BigDecimal.ZERO, BigDecimal::add)
            .setScale(2, RoundingMode.HALF_UP);
    }

    private BigDecimal sumReceivedFinal(List<PhotographyOrderEntity> entities) {
        return entities.stream()
            .filter(entity -> entity.getFinalReceivedAt() != null)
            .map(entity -> entity.getFinalAmount() == null ? BigDecimal.ZERO : entity.getFinalAmount())
            .reduce(BigDecimal.ZERO, BigDecimal::add)
            .setScale(2, RoundingMode.HALF_UP);
    }

    private BigDecimal sumPendingFinal(List<PhotographyOrderEntity> entities) {
        return entities.stream()
            .filter(entity -> entity.getFinalReceivedAt() == null)
            .map(entity -> entity.getFinalAmount() == null ? BigDecimal.ZERO : entity.getFinalAmount())
            .reduce(BigDecimal.ZERO, BigDecimal::add)
            .setScale(2, RoundingMode.HALF_UP);
    }

    private BigDecimal sumReceivedAmount(List<PhotographyOrderEntity> entities) {
        return sumReceivedDeposit(entities).add(sumReceivedFinal(entities)).setScale(2, RoundingMode.HALF_UP);
    }

    private boolean isInMonth(PhotographyOrderEntity entity, YearMonth month) {
        return entity.getShootAt() != null && YearMonth.from(entity.getShootAt()).equals(month);
    }

    private boolean isInDate(PhotographyOrderEntity entity, LocalDate date) {
        return entity.getShootAt() != null && entity.getShootAt().toLocalDate().equals(date);
    }

    private YearMonth parseYearMonth(String anchor, YearMonth fallback) {
        try {
            return StringUtils.hasText(anchor) ? YearMonth.parse(anchor.trim()) : fallback;
        } catch (Exception ex) {
            return fallback;
        }
    }

    private int parseYear(String anchor, int fallback) {
        try {
            return StringUtils.hasText(anchor) ? Integer.parseInt(anchor.trim()) : fallback;
        } catch (Exception ex) {
            return fallback;
        }
    }

    private LocalDate parseLocalDate(String value, LocalDate fallback) {
        try {
            return StringUtils.hasText(value) ? LocalDate.parse(value.trim()) : fallback;
        } catch (Exception ex) {
            return fallback;
        }
    }

    private String toWeekdayShortLabel(LocalDate date) {
        return date.getDayOfWeek().getDisplayName(TextStyle.NARROW, Locale.CHINA);
    }

    private List<PhotographyOrderResponse> toResponses(List<PhotographyOrderEntity> entities) {
        if (entities.isEmpty()) {
            return List.of();
        }

        Map<Long, String> accountNames = loadAccountNames(entities);
        Map<Long, List<PhotographyOrderCostItemResponse>> costsByOrder = loadOrderCosts(entities);
        return entities.stream()
            .sorted(Comparator
                .comparing(PhotographyOrderEntity::getShootAt, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(PhotographyOrderEntity::getSortOrder, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(PhotographyOrderEntity::getId, Comparator.nullsLast(Comparator.reverseOrder())))
            .map(entity -> toResponse(entity, accountNames, costsByOrder.getOrDefault(entity.getId(), List.of())))
            .toList();
    }

    /** 批量加载订单关联的摄影成本明细；查询失败返回空 map（不影响订单列表展示） */
    private Map<Long, List<PhotographyOrderCostItemResponse>> loadOrderCosts(List<PhotographyOrderEntity> entities) {
        Set<Long> orderIds = entities.stream()
            .map(PhotographyOrderEntity::getId)
            .filter(id -> id != null)
            .collect(Collectors.toSet());
        if (orderIds.isEmpty()) {
            return Map.of();
        }
        try {
            Long userId = entities.get(0).getUserId();
            return financeClient.listPhotographyCostsByOrders(userId, orderIds).stream()
                .filter(cost -> cost.orderId() != null)
                .collect(Collectors.groupingBy(
                    com.example.app.service.PhotographyAccountingService.PhotographyCostView::orderId,
                    Collectors.mapping(cost -> {
                        PhotographyOrderCostItemResponse item = new PhotographyOrderCostItemResponse();
                        item.setId(cost.id());
                        item.setAmount(cost.amount());
                        item.setOccurredAt(cost.occurredAt());
                        item.setRemark(cost.remark());
                        return item;
                    },
                    Collectors.toList())));
        } catch (Exception ex) {
            return Map.of();
        }
    }

    private Map<Long, String> loadAccountNames(List<PhotographyOrderEntity> entities) {
        Set<Long> accountIds = entities.stream()
            .flatMap(entity -> Stream.of(entity.getDepositAccountId(), entity.getFinalAccountId()))
            .filter(id -> id != null)
            .collect(Collectors.toSet());

        if (accountIds.isEmpty()) {
            return Collections.emptyMap();
        }

        Long userId = entities.get(0).getUserId();
        return financeClient.loadAccountNames(userId, accountIds);
    }

    private PhotographyOrderResponse toResponse(
        PhotographyOrderEntity entity,
        Map<Long, String> accountNames,
        List<PhotographyOrderCostItemResponse> costs
    ) {
        PhotographyOrderResponse response = new PhotographyOrderResponse();
        response.setId(entity.getId());
        response.setOrderNo(entity.getOrderNo());
        response.setUserId(entity.getUserId());
        response.setContactInfo(entity.getContactInfo());
        response.setOrderType(entity.getOrderType());
        response.setStatus(entity.getStatus());
        response.setShootAt(entity.getShootAt());
        response.setTotalAmount(entity.getTotalAmount());
        response.setDepositAmount(entity.getDepositAmount());
        response.setFinalAmount(entity.getFinalAmount());
        response.setDepositAccountId(entity.getDepositAccountId());
        response.setDepositAccountName(resolveAccountName(accountNames, entity.getDepositAccountId()));
        response.setDepositTransactionId(entity.getDepositTransactionId());
        response.setDepositReceivedAt(entity.getDepositReceivedAt());
        response.setFinalAccountId(entity.getFinalAccountId());
        response.setFinalAccountName(resolveAccountName(accountNames, entity.getFinalAccountId()));
        response.setFinalTransactionId(entity.getFinalTransactionId());
        response.setFinalReceivedAt(entity.getFinalReceivedAt());
        response.setAddress(entity.getAddress());
        response.setRemark(entity.getRemark());
        response.setSortOrder(entity.getSortOrder());
        response.setCosts(costs == null ? List.of() : costs);
        BigDecimal totalCost = (costs == null ? List.<PhotographyOrderCostItemResponse>of() : costs).stream()
            .map(PhotographyOrderCostItemResponse::getAmount)
            .filter(amount -> amount != null)
            .reduce(BigDecimal.ZERO, BigDecimal::add)
            .setScale(2, RoundingMode.HALF_UP);
        response.setTotalCost(totalCost);
        // 净利润 = 订金 + 尾款 - 关联成本；按订单金额计算，与尾款是否到账无关
        BigDecimal receivedIncome = (entity.getDepositAmount() == null ? BigDecimal.ZERO : entity.getDepositAmount())
            .add(entity.getFinalAmount() == null ? BigDecimal.ZERO : entity.getFinalAmount());
        response.setNetProfit(receivedIncome.subtract(totalCost).setScale(2, RoundingMode.HALF_UP));
        response.setCreatedAt(entity.getCreatedAt());
        response.setUpdatedAt(entity.getUpdatedAt());
        return response;
    }

    private String resolveAccountName(Map<Long, String> accountNames, Long accountId) {
        if (accountId == null) {
            return null;
        }
        return accountNames.get(accountId);
    }
}
