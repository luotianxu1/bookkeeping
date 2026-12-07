package com.example.app.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.app.dto.MergedTransactionRow;
import com.example.app.dto.TransactionAnalysisCategoryBreakdownResponse;
import com.example.app.dto.TransactionAnalysisPeriodSummaryResponse;
import com.example.app.dto.TransactionAnalysisResponse;
import com.example.app.dto.TransactionAnalysisSummaryResponse;
import com.example.app.dto.TransactionAnalysisTrendPointResponse;
import com.example.app.dto.TransactionPageResponse;
import com.example.app.dto.TransactionRequest;
import com.example.app.dto.TransactionResponse;
import com.example.app.dto.SavingsAllocation;
import com.example.app.entity.AccountEntity;
import com.example.app.entity.AccountTypeEntity;
import com.example.app.entity.CategoryEntity;
import com.example.app.entity.DebtRecordEntity;
import com.example.app.entity.HumanRelationRecordEntity;
import com.example.app.entity.TransactionEntity;
import com.example.app.mapper.AccountMapper;
import com.example.app.mapper.AccountTypeMapper;
import com.example.app.mapper.CategoryMapper;
import com.example.app.mapper.DebtRecordMapper;
import com.example.app.mapper.HumanRelationRecordMapper;
import com.example.app.mapper.TransactionMapper;
import com.example.tool.mapper.PhotographyOrderMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class TransactionService {

    private static final String TYPE_EXPENSE = "expense";
    private static final String TYPE_INCOME = "income";
    private static final String TYPE_TRANSFER = "transfer";
    private static final String SOURCE_TRANSACTION = "transaction";
    private static final String SOURCE_DEBT_RECORD = "debt_record";
    private static final String SOURCE_HUMAN_RELATION_RECORD = "human_relation_record";
    private static final String CASH_ACCOUNT_TYPE_CODE = "cash";
    private static final String DEBT_DIRECTION_PAYABLE = "payable";
    private static final String DEBT_DIRECTION_RECEIVABLE = "receivable";
    private static final String DEBT_RECORD_TYPE_BORROW = "borrow";
    private static final String DEBT_RECORD_TYPE_REPAYMENT = "repayment";
    private static final String HUMAN_RELATION_DIRECTION_OUTGOING = "outgoing";
    private static final String HUMAN_RELATION_DIRECTION_INCOMING = "incoming";
    private static final String DEBT_RECORD_ACTIVE_STATUS = "active";
    private static final String HUMAN_RELATION_RECORD_ACTIVE_STATUS = "active";
    private static final String DEFAULT_CURRENCY_CODE = "CNY";
    private static final String DEFAULT_STATUS = "normal";
    private static final String VOIDED_STATUS = "voided";
    private static final String ACTIVE_ACCOUNT_STATUS = "active";
    private static final String ACTIVE_CATEGORY_STATUS = "active";
    private static final String PERIOD_MONTH = "month";
    private static final String PERIOD_YEAR = "year";
    private static final String CATEGORY_COLOR_INCOME = "#F43F5E";
    private static final String CATEGORY_COLOR_EXPENSE = "#10B981";
    private static final String CATEGORY_COLOR_DEBT = "#F59E0B";
    private static final String CATEGORY_COLOR_HUMAN_RELATION = "#8B5CF6";
    private static final DateTimeFormatter TRANSACTION_NO_TIME_FORMAT = DateTimeFormatter.ofPattern("yyyyMMddHHmmssSSS");
    private static final int DEFAULT_PAGE_SIZE = 50;
    private static final int MAX_PAGE_SIZE = 200;

    private final AccountingIdempotencyService idempotency;
    private final SavingsAllocationService savings;
    private final TransactionMapper transactionMapper;
    private final AccountMapper accountMapper;
    private final AccountTypeMapper accountTypeMapper;
    private final CategoryMapper categoryMapper;
    private final DebtRecordMapper debtRecordMapper;
    private final HumanRelationRecordMapper humanRelationRecordMapper;
    private final PhotographyOrderMapper photographyOrderMapper;

    public TransactionService(
        TransactionMapper transactionMapper,
        AccountMapper accountMapper,
        AccountTypeMapper accountTypeMapper,
        CategoryMapper categoryMapper,
        DebtRecordMapper debtRecordMapper,
        HumanRelationRecordMapper humanRelationRecordMapper,
        AccountingIdempotencyService idempotency,
        SavingsAllocationService savings,
        PhotographyOrderMapper photographyOrderMapper
    ) {
        this.idempotency = idempotency;
        this.savings = savings;
        this.transactionMapper = transactionMapper;
        this.accountMapper = accountMapper;
        this.accountTypeMapper = accountTypeMapper;
        this.categoryMapper = categoryMapper;
        this.debtRecordMapper = debtRecordMapper;
        this.humanRelationRecordMapper = humanRelationRecordMapper;
        this.photographyOrderMapper = photographyOrderMapper;
    }

    public List<TransactionResponse> list(Long userId, String type, Long accountId) {
        LambdaQueryWrapper<TransactionEntity> wrapper = new LambdaQueryWrapper<TransactionEntity>()
            .eq(userId != null, TransactionEntity::getUserId, userId)
            .eq(StringUtils.hasText(type), TransactionEntity::getType, type)
            .eq(accountId != null, TransactionEntity::getAccountId, accountId)
            .eq(TransactionEntity::getStatus, DEFAULT_STATUS)
            .orderByDesc(TransactionEntity::getOccurredAt)
            .orderByDesc(TransactionEntity::getId);

        List<TransactionEntity> transactions = transactionMapper.selectList(wrapper);
        List<DebtRecordEntity> debtRecords = loadDebtRecords(userId, type, accountId);
        List<HumanRelationRecordEntity> humanRelationRecords = loadHumanRelationRecords(userId, type, accountId);
        return mergeResponses(transactions, debtRecords, humanRelationRecords);
    }

    /**
     * 合并流水 + 债务/人情记录后，按现金账户过滤并截取日期区间。
     * 口径与流水页（/finance/transactions 本月统计）保持一致。
     */
    public List<TransactionResponse> listMergedCashTransactions(Collection<Long> userIds, LocalDate startDate, LocalDate endDate) {
        Set<Long> cashAccountIds = loadCashAccountIds(userIds);
        if (cashAccountIds.isEmpty()) {
            return List.of();
        }
        return loadMergedTransactions(userIds, null, null, startDate, endDate, cashAccountIds);
    }

    public TransactionPageResponse page(
        List<Long> userIds,
        String type,
        Long accountId,
        LocalDate startDate,
        LocalDate endDate,
        String sortOrder,
        boolean cashOnly,
        Integer page,
        Integer pageSize
    ) {
        return page(userIds, type, accountId, startDate, endDate, sortOrder, cashOnly, page, pageSize, null);
    }

    public TransactionPageResponse page(List<Long> userIds, String type, Long accountId, LocalDate startDate,
        LocalDate endDate, String sortOrder, boolean cashOnly, Integer page, Integer pageSize,
        com.example.app.dto.TransactionSearch search) {
        int normalizedPageSize = normalizePageSize(pageSize);
        int normalizedPage = page == null || page < 1 ? 1 : page;
        Set<Long> cashAccountIds = cashOnly ? loadCashAccountIds(userIds) : null;
        boolean emptyResult = (cashAccountIds != null && cashAccountIds.isEmpty())
            || userIds == null || userIds.isEmpty();

        LocalDateTime startTime = startDate == null ? null : startDate.atStartOfDay();
        LocalDateTime endTime = endDate == null ? null : endDate.plusDays(1).atStartOfDay();

        long total = 0;
        BigDecimal incomeTotal = BigDecimal.ZERO;
        BigDecimal expenseTotal = BigDecimal.ZERO;
        List<TransactionResponse> items = List.of();

        // 排序、过滤、分页全部下推数据库：UNION ALL 三表后由 SQL 完成 ORDER BY + LIMIT，
        // 仅对当页数据批量补齐账户/分类信息，避免全量加载内存后排序分页
        if (!emptyResult) {
            var sums = transactionMapper.summarizeMerged(
                userIds, type, accountId, startTime, endTime, cashAccountIds, search);
            total = sums.getTotal();
            if (total > 0) {
                incomeTotal = sums.getIncomeTotal();
                expenseTotal = sums.getExpenseTotal();

                int totalPages = (int) Math.ceil((double) total / normalizedPageSize);
                int resolvedPage = Math.min(normalizedPage, totalPages);
                int offset = Math.min((resolvedPage - 1) * normalizedPageSize, (int) total);
                List<MergedTransactionRow> rows = transactionMapper.selectMergedPage(
                    userIds, type, accountId, startTime, endTime, cashAccountIds,
                    sortOrder, offset, normalizedPageSize, search);
                items = toMergedRowResponses(rows);
            }
        }

        int totalInt = (int) total;
        int totalPages = totalInt == 0 ? 1 : (int) Math.ceil((double) totalInt / normalizedPageSize);
        int resolvedPage = Math.min(normalizedPage, totalPages);

        TransactionPageResponse response = new TransactionPageResponse();
        response.setItems(items);
        response.setTotal(totalInt);
        response.setPage(resolvedPage);
        response.setPageSize(normalizedPageSize);
        response.setTotalPages(totalPages);
        response.setIncomeTotal(incomeTotal);
        response.setExpenseTotal(expenseTotal);
        response.setBalanceTotal(incomeTotal.subtract(expenseTotal));
        return response;
    }

    public TransactionAnalysisResponse getAnalysis(Long userId, String period, String month, Integer year) {
        if (userId == null) {
            throw new IllegalArgumentException("用户不存在");
        }

        String normalizedPeriod = normalizePeriod(period);
        YearMonth selectedMonth = PERIOD_YEAR.equals(normalizedPeriod) ? null : parseMonth(month);
        int selectedYear = PERIOD_YEAR.equals(normalizedPeriod)
            ? (year == null ? LocalDate.now().getYear() : year) : selectedMonth.getYear();
        LocalDate startDate = selectedMonth == null ? LocalDate.of(selectedYear, 1, 1) : selectedMonth.atDay(1);
        LocalDate endDate = selectedMonth == null ? LocalDate.of(selectedYear, 12, 31) : selectedMonth.atEndOfMonth();
        List<TransactionResponse> cashTransactions = listMergedCashTransactions(List.of(userId), startDate, endDate);

        TransactionAnalysisResponse response = new TransactionAnalysisResponse();
        response.setUserId(userId);
        response.setPeriod(normalizedPeriod);

        if (PERIOD_YEAR.equals(normalizedPeriod)) {
            response.setYear(selectedYear);

            List<TransactionResponse> selectedTransactions = filterTransactionsByYear(cashTransactions, selectedYear);
            response.setSummary(buildSummary(selectedTransactions));
            response.setIncomeBreakdown(buildBreakdown(selectedTransactions, TYPE_INCOME));
            response.setExpenseBreakdown(buildBreakdown(selectedTransactions, TYPE_EXPENSE));
            response.setTrendPoints(buildYearTrendPoints(selectedYear, selectedTransactions));
            response.setPeriodSummaries(buildYearPeriodSummaries(selectedYear, selectedTransactions));
            return response;
        }

        response.setMonth(selectedMonth.toString());
        response.setYear(selectedMonth.getYear());

        List<TransactionResponse> selectedTransactions = filterTransactionsByMonth(cashTransactions, selectedMonth);
        response.setSummary(buildSummary(selectedTransactions));
        response.setIncomeBreakdown(buildBreakdown(selectedTransactions, TYPE_INCOME));
        response.setExpenseBreakdown(buildBreakdown(selectedTransactions, TYPE_EXPENSE));
        response.setTrendPoints(buildMonthTrendPoints(selectedMonth, selectedTransactions));
        response.setPeriodSummaries(buildMonthPeriodSummaries(selectedMonth, selectedTransactions));
        return response;
    }

    @Transactional
    public TransactionResponse create(TransactionRequest request) {
        accountMapper.lockUserForWrite(request.getUserId());
        return idempotency.execute(request.getUserId(), "cash-transaction", request.getRequestId(), request,
            TransactionResponse.class, () -> doCreate(request));
    }

    private TransactionResponse doCreate(TransactionRequest request) {
        String type = normalizeTransactionType(request.getType());
        if (TYPE_TRANSFER.equals(type)) {
            return doCreateTransfer(request);
        }

        AccountEntity account = requireCashAccount(request.getUserId(), request.getAccountId());
        CategoryEntity category = requireCategory(request.getUserId(), request.getCategoryId(), type);
        BigDecimal amount = request.getAmount().setScale(2, RoundingMode.HALF_UP);

        TransactionEntity entity = new TransactionEntity();
        entity.setTransactionNo(generateTransactionNo(type));
        entity.setUserId(request.getUserId());
        entity.setType(type);
        entity.setAmount(amount);
        entity.setCurrencyCode(account.getCurrencyCode());
        entity.setAccountId(account.getId());
        entity.setCategoryId(category.getId());
        Long photographyOrderId = normalizePhotographyOrderId(request.getUserId(), type, request.getPhotographyOrderId());
        entity.setPhotographyOrderId(photographyOrderId);
        entity.setPhotographyExpense(normalizePhotographyExpense(type, request.getPhotographyExpense(), photographyOrderId));
        entity.setTitle(buildTitle(request, category));
        entity.setRemark(request.getRemark());
        entity.setOccurredAt(request.getOccurredAt());
        entity.setStatus(DEFAULT_STATUS);
        transactionMapper.insert(entity);

        applyFinancialChange(entity, Map.of(), request.getSavingsAllocations(), false);

        return toTransactionResponse(transactionMapper.selectById(entity.getId()), account, category, null, null);
    }

    @Transactional
    public TransactionResponse createTransfer(TransactionRequest request) {
        accountMapper.lockUserForWrite(request.getUserId());
        return idempotency.execute(request.getUserId(), "cash-transaction", request.getRequestId(), request,
            TransactionResponse.class, () -> doCreateTransfer(request));
    }

    private TransactionResponse doCreateTransfer(TransactionRequest request) {
        AccountEntity fromAccount = requireTransferAccounts(request);
        AccountEntity toAccount = requireCashAccount(request.getUserId(), request.getToAccountId());
        requireSameCurrency(fromAccount, toAccount);
        BigDecimal amount = request.getAmount().setScale(2, RoundingMode.HALF_UP);

        TransactionEntity entity = new TransactionEntity();
        entity.setTransactionNo(generateTransactionNo(TYPE_TRANSFER));
        entity.setUserId(request.getUserId());
        entity.setType(TYPE_TRANSFER);
        entity.setAmount(amount);
        entity.setCurrencyCode(fromAccount.getCurrencyCode());
        entity.setFromAccountId(fromAccount.getId());
        entity.setToAccountId(toAccount.getId());
        entity.setPhotographyExpense(false);
        entity.setPhotographyOrderId(null);
        entity.setTitle(buildTransferTitle(request, fromAccount, toAccount));
        entity.setRemark(request.getRemark());
        entity.setOccurredAt(request.getOccurredAt());
        entity.setStatus(DEFAULT_STATUS);
        transactionMapper.insert(entity);

        applyFinancialChange(entity, Map.of(), request.getSavingsAllocations(), false);

        return toTransactionResponse(transactionMapper.selectById(entity.getId()), null, null, fromAccount, toAccount);
    }

    @Transactional
    public TransactionResponse update(Long id, TransactionRequest request) {
        accountMapper.lockUserForWrite(request.getUserId());
        TransactionEntity transaction = requireEditableTransaction(id, request.getUserId());
        requireUnlinkedExpense(transaction);
        String newType = normalizeTransactionType(request.getType());
        BigDecimal amount = request.getAmount().setScale(2, RoundingMode.HALF_UP);

        // 按新旧流水的净变化校验最终余额，避免中间回滚暂时侵占目标预留。
        Map<Long, BigDecimal> previousEffects = cashEffects(transaction);

        if (TYPE_TRANSFER.equals(newType)) {
            AccountEntity fromAccount = requireTransferAccounts(request);
            AccountEntity toAccount = requireCashAccount(request.getUserId(), request.getToAccountId());
            requireSameCurrency(fromAccount, toAccount);

            transaction.setType(TYPE_TRANSFER);
            transaction.setAmount(amount);
            transaction.setCurrencyCode(fromAccount.getCurrencyCode());
            transaction.setAccountId(null);
            transaction.setCategoryId(null);
            transaction.setFromAccountId(fromAccount.getId());
            transaction.setToAccountId(toAccount.getId());
            transaction.setPhotographyExpense(false);
            transaction.setPhotographyOrderId(null);
            transaction.setTitle(buildTransferTitle(request, fromAccount, toAccount));
            transaction.setRemark(request.getRemark());
            transaction.setOccurredAt(request.getOccurredAt());
            transactionMapper.updateById(transaction);

            applyFinancialChange(transaction, previousEffects, request.getSavingsAllocations(), false);
            return toTransactionResponse(transactionMapper.selectById(transaction.getId()), null, null, fromAccount, toAccount);
        }

        AccountEntity account = requireCashAccount(request.getUserId(), request.getAccountId());
        CategoryEntity category = requireCategory(request.getUserId(), request.getCategoryId(), newType);

        transaction.setType(newType);
        transaction.setAmount(amount);
        transaction.setCurrencyCode(account.getCurrencyCode());
        transaction.setAccountId(account.getId());
        transaction.setCategoryId(category.getId());
        Long photographyOrderId = normalizePhotographyOrderId(request.getUserId(), newType, request.getPhotographyOrderId());
        transaction.setPhotographyOrderId(photographyOrderId);
        transaction.setPhotographyExpense(normalizePhotographyExpense(newType, request.getPhotographyExpense(), photographyOrderId));
        transaction.setFromAccountId(null);
        transaction.setToAccountId(null);
        transaction.setTitle(buildTitle(request, category));
        transaction.setRemark(request.getRemark());
        transaction.setOccurredAt(request.getOccurredAt());
        transactionMapper.updateById(transaction);

        applyFinancialChange(transaction, previousEffects, request.getSavingsAllocations(), false);
        return toTransactionResponse(transactionMapper.selectById(transaction.getId()), account, category, null, null);
    }

    @Transactional
    public boolean delete(Long id, Long userId) {
        accountMapper.lockUserForWrite(userId);
        TransactionEntity transaction = transactionMapper.selectById(id);
        if (transaction == null || !DEFAULT_STATUS.equals(transaction.getStatus()) || !userId.equals(transaction.getUserId())) {
            return false;
        }

        requireUnmanagedTransaction(transaction);
        if (transaction.getOriginalTransactionId() == null) requireUnlinkedExpense(transaction);
        applyFinancialChange(transaction, cashEffects(transaction), List.of(), true);
        transaction.setStatus(VOIDED_STATUS);
        transactionMapper.updateById(transaction);
        return true;
    }

    public List<SavingsAllocation> savingsAllocations(long id, long userId) {
        requireEditableTransaction(id, userId);
        return savings.allocations(id);
    }

    private void requireSameCurrency(AccountEntity from, AccountEntity to) {
        if (!java.util.Objects.equals(from.getCurrencyCode(), to.getCurrencyCode()))
            throw new IllegalArgumentException("转账账户币种必须一致");
    }

    private Map<Long, BigDecimal> cashEffects(TransactionEntity transaction) {
        if (TYPE_TRANSFER.equals(transaction.getType())) {
            return Map.of(transaction.getFromAccountId(), transaction.getAmount().negate(),
                transaction.getToAccountId(), transaction.getAmount());
        }
        return Map.of(transaction.getAccountId(), TYPE_INCOME.equals(transaction.getType())
            ? transaction.getAmount() : transaction.getAmount().negate());
    }

    private void applyFinancialChange(TransactionEntity transaction, Map<Long, BigDecimal> before,
        List<SavingsAllocation> allocations, boolean voiding) {
        var after = voiding ? Map.<Long, BigDecimal>of() : cashEffects(transaction);
        savings.replace(transaction.getUserId(), transaction.getId(), voiding ? null : transaction, allocations);
        Set<Long> accountIds = new java.util.HashSet<>(before.keySet());
        accountIds.addAll(after.keySet());
        var deltas = new LinkedHashMap<Long, BigDecimal>();
        for (Long accountId : accountIds) {
            var account = requireOwnedAccount(transaction.getUserId(), accountId);
            BigDecimal delta = after.getOrDefault(accountId, BigDecimal.ZERO).subtract(before.getOrDefault(accountId, BigDecimal.ZERO));
            BigDecimal balanceAfter = currentBalanceOf(account).add(delta);
            if (balanceAfter.signum() < 0 && delta.signum() < 0) throw new IllegalArgumentException("账户余额不足");
            deltas.put(accountId, delta);
        }
        for (var change : deltas.entrySet()) {
            int updated = change.getValue().signum() >= 0
                ? accountMapper.addBalance(change.getKey(), change.getValue())
                : accountMapper.subtractBalanceIfSufficient(change.getKey(), change.getValue().negate());
            if (updated == 0) throw new IllegalArgumentException("账户余额不足");
        }
    }

    private void requireUnlinkedExpense(TransactionEntity transaction) {
        if (transaction.getOriginalTransactionId() != null) {
            throw new IllegalArgumentException("到账记录不能直接修改，请撤销后重新登记");
        }
        if ((transaction.getReimbursementAmount() != null && transaction.getReimbursementAmount().signum() > 0)
            || transactionMapper.selectCount(new LambdaQueryWrapper<TransactionEntity>()
                .eq(TransactionEntity::getUserId, transaction.getUserId())
                .eq(TransactionEntity::getOriginalTransactionId, transaction.getId())
                .eq(TransactionEntity::getStatus, DEFAULT_STATUS)) > 0) {
            throw new IllegalArgumentException("请先撤销关联到账并取消报销计划，再修改或删除原支出");
        }
    }

    private String normalizeTransactionType(String type) {
        if (TYPE_EXPENSE.equals(type) || TYPE_INCOME.equals(type) || TYPE_TRANSFER.equals(type)) {
            return type;
        }
        throw new IllegalArgumentException("流水类型仅支持支出、收入或转账");
    }

    private boolean normalizePhotographyExpense(String type, Boolean value, Long photographyOrderId) {
        // 关联了具体摄影订单的支出一律视为摄影支出
        return TYPE_EXPENSE.equals(type) && (Boolean.TRUE.equals(value) || photographyOrderId != null);
    }

    /** 摄影支出可选关联订单：仅支出流水允许，订单必须存在且归属当前用户；非支出一律清空。 */
    private Long normalizePhotographyOrderId(Long userId, String type, Long orderId) {
        if (!TYPE_EXPENSE.equals(type) || orderId == null) {
            return null;
        }
        var order = photographyOrderMapper.selectById(orderId);
        if (order == null || !userId.equals(order.getUserId())) {
            throw new IllegalArgumentException("关联的摄影订单不存在");
        }
        return orderId;
    }

    private AccountEntity requireTransferAccounts(TransactionRequest request) {
        if (request.getFromAccountId() == null || request.getToAccountId() == null) {
            throw new IllegalArgumentException("请选择转出账户和转入账户");
        }
        if (request.getFromAccountId().equals(request.getToAccountId())) {
            throw new IllegalArgumentException("转出账户和转入账户不能相同");
        }
        return requireCashAccount(request.getUserId(), request.getFromAccountId());
    }

    private String buildTransferTitle(TransactionRequest request, AccountEntity fromAccount, AccountEntity toAccount) {
        if (StringUtils.hasText(request.getTitle())) {
            return request.getTitle();
        }
        if (StringUtils.hasText(request.getRemark())) {
            return request.getRemark().length() > 120 ? request.getRemark().substring(0, 120) : request.getRemark();
        }
        return fromAccount.getName() + "转入" + toAccount.getName();
    }

    private String normalizePeriod(String period) {
        if (!StringUtils.hasText(period)) {
            return PERIOD_MONTH;
        }
        if (!PERIOD_MONTH.equals(period) && !PERIOD_YEAR.equals(period)) {
            throw new IllegalArgumentException("分析周期仅支持 month 或 year");
        }
        return period;
    }

    private YearMonth parseMonth(String month) {
        if (!StringUtils.hasText(month)) {
            return YearMonth.now();
        }

        try {
            return YearMonth.parse(month);
        } catch (Exception exception) {
            throw new IllegalArgumentException("月份格式应为 yyyy-MM");
        }
    }

    private AccountEntity requireCashAccount(Long userId, Long accountId) {
        AccountEntity account = requireOwnedAccount(userId, accountId);

        AccountTypeEntity accountType = accountTypeMapper.selectById(account.getAccountTypeId());
        if (accountType == null || !CASH_ACCOUNT_TYPE_CODE.equals(accountType.getCode())) {
            throw new IllegalArgumentException("请选择现金账户");
        }
        return account;
    }

    private AccountEntity requireOwnedAccount(Long userId, Long accountId) {
        AccountEntity account = accountMapper.selectById(accountId);
        if (account == null || !userId.equals(account.getUserId())) {
            throw new IllegalArgumentException("账户不存在");
        }
        return account;
    }

    private CategoryEntity requireCategory(Long userId, Long categoryId, String type) {
        CategoryEntity category = categoryMapper.selectById(categoryId);
        if (category == null) {
            throw new IllegalArgumentException("分类不存在");
        }
        if (category.getUserId() != null && !userId.equals(category.getUserId())) {
            throw new IllegalArgumentException("分类不存在");
        }
        if (!type.equals(category.getType())) {
            throw new IllegalArgumentException("分类类型与流水类型不一致");
        }
        if (!ACTIVE_CATEGORY_STATUS.equals(category.getStatus())) {
            throw new IllegalArgumentException("分类不可用");
        }
        if (categoryMapper.countActiveChildrenForUser(category.getId(), userId) > 0) {
            throw new IllegalArgumentException("请选择二级分类");
        }
        return category;
    }

    private String buildTitle(TransactionRequest request, CategoryEntity category) {
        if (StringUtils.hasText(request.getTitle())) {
            return request.getTitle();
        }
        if (StringUtils.hasText(request.getRemark())) {
            return request.getRemark().length() > 120 ? request.getRemark().substring(0, 120) : request.getRemark();
        }
        return category.getName();
    }

    private TransactionEntity requireEditableTransaction(Long id, Long userId) {
        TransactionEntity transaction = transactionMapper.selectById(id);
        if (transaction == null || !DEFAULT_STATUS.equals(transaction.getStatus()) || !userId.equals(transaction.getUserId())) {
            throw new IllegalArgumentException("收支记录不存在");
        }
        requireUnmanagedTransaction(transaction);
        return transaction;
    }

    private void requireUnmanagedTransaction(TransactionEntity transaction) {
        if (transaction.getTransactionNo() != null && transaction.getTransactionNo().startsWith("TD-"))
            throw new IllegalArgumentException("定期存款关联流水请在定期存款中修改或撤销");
    }

    private BigDecimal currentBalanceOf(AccountEntity account) {
        return account.getCurrentBalance() == null ? BigDecimal.ZERO : account.getCurrentBalance();
    }

    private String generateTransactionNo(String type) {
        String prefix = TYPE_INCOME.equals(type) ? "IN" : TYPE_TRANSFER.equals(type) ? "TR" : "EX";
        String timePart = LocalDateTime.now().format(TRANSACTION_NO_TIME_FORMAT);
        String randomPart = UUID.randomUUID().toString().replace("-", "").substring(0, 6).toUpperCase();
        return prefix + timePart + randomPart;
    }

    private int normalizePageSize(Integer pageSize) {
        if (pageSize == null || pageSize <= 0) {
            return DEFAULT_PAGE_SIZE;
        }
        return Math.min(pageSize, MAX_PAGE_SIZE);
    }

    private List<TransactionResponse> loadMergedTransactions(
        Collection<Long> userIds,
        String type,
        Long accountId,
        LocalDate startDate,
        LocalDate endDate,
        Set<Long> cashAccountIds
    ) {
        if (userIds == null || userIds.isEmpty()) {
            return List.of();
        }
        LocalDateTime startTime = startDate == null ? null : startDate.atStartOfDay();
        LocalDateTime endTime = endDate == null ? null : endDate.plusDays(1).atStartOfDay();
        if (cashAccountIds != null && cashAccountIds.isEmpty()) {
            return List.of();
        }

        // 日期区间与现金账户过滤下推到 SQL，避免全表加载后内存过滤
        LambdaQueryWrapper<TransactionEntity> wrapper = new LambdaQueryWrapper<TransactionEntity>()
            .in(TransactionEntity::getUserId, userIds)
            .eq(StringUtils.hasText(type), TransactionEntity::getType, type)
            .eq(accountId != null, TransactionEntity::getAccountId, accountId)
            .ge(startTime != null, TransactionEntity::getOccurredAt, startTime)
            .lt(endTime != null, TransactionEntity::getOccurredAt, endTime)
            .in(cashAccountIds != null, TransactionEntity::getAccountId, cashAccountIds)
            .eq(TransactionEntity::getStatus, DEFAULT_STATUS)
            .orderByDesc(TransactionEntity::getOccurredAt)
            .orderByDesc(TransactionEntity::getId);

        List<TransactionEntity> transactions = transactionMapper.selectList(wrapper);
        List<DebtRecordEntity> debtRecords = loadDebtRecords(userIds, type, accountId, startTime, endTime, cashAccountIds);
        List<HumanRelationRecordEntity> humanRelationRecords =
            loadHumanRelationRecords(userIds, type, accountId, startTime, endTime, cashAccountIds);
        return mergeResponses(transactions, debtRecords, humanRelationRecords);
    }

    private List<TransactionResponse> mergeResponses(
        List<TransactionEntity> transactions,
        List<DebtRecordEntity> debtRecords,
        List<HumanRelationRecordEntity> humanRelationRecords
    ) {
        if (transactions.isEmpty() && debtRecords.isEmpty() && humanRelationRecords.isEmpty()) {
            return List.of();
        }

        Set<Long> accountIds = transactions.stream()
            .map(TransactionEntity::getAccountId)
            .filter(id -> id != null)
            .collect(Collectors.toSet());
        accountIds.addAll(transactions.stream()
            .map(TransactionEntity::getFromAccountId)
            .filter(id -> id != null)
            .collect(Collectors.toSet()));
        accountIds.addAll(transactions.stream()
            .map(TransactionEntity::getToAccountId)
            .filter(id -> id != null)
            .collect(Collectors.toSet()));
        accountIds.addAll(debtRecords.stream()
            .map(DebtRecordEntity::getAccountId)
            .filter(id -> id != null)
            .collect(Collectors.toSet()));
        accountIds.addAll(debtRecords.stream()
            .map(DebtRecordEntity::getFundingAccountId)
            .filter(id -> id != null)
            .collect(Collectors.toSet()));
        accountIds.addAll(humanRelationRecords.stream()
            .map(HumanRelationRecordEntity::getAccountId)
            .filter(id -> id != null)
            .collect(Collectors.toSet()));
        accountIds.addAll(humanRelationRecords.stream()
            .map(HumanRelationRecordEntity::getFundingAccountId)
            .filter(id -> id != null)
            .collect(Collectors.toSet()));
        Set<Long> categoryIds = transactions.stream()
            .map(TransactionEntity::getCategoryId)
            .filter(id -> id != null)
            .collect(Collectors.toSet());

        Map<Long, AccountEntity> accounts = accountIds.isEmpty()
            ? Collections.emptyMap()
            : accountMapper.selectByIds(accountIds).stream().collect(Collectors.toMap(AccountEntity::getId, Function.identity()));
        Map<Long, CategoryEntity> categories = categoryIds.isEmpty()
            ? Collections.emptyMap()
            : categoryMapper.selectByIds(categoryIds).stream().collect(Collectors.toMap(CategoryEntity::getId, Function.identity()));

        List<TransactionResponse> expenseIncomeResponses = transactions.stream()
            .map(transaction -> toTransactionResponse(
                transaction,
                transaction.getAccountId() == null ? null : accounts.get(transaction.getAccountId()),
                transaction.getCategoryId() == null ? null : categories.get(transaction.getCategoryId()),
                transaction.getFromAccountId() == null ? null : accounts.get(transaction.getFromAccountId()),
                transaction.getToAccountId() == null ? null : accounts.get(transaction.getToAccountId())
            ))
            .toList();
        List<TransactionResponse> debtResponses = debtRecords.stream()
            .map(record -> toDebtRecordResponse(
                record,
                accounts.get(record.getAccountId()),
                accounts.get(record.getFundingAccountId())
            ))
            .toList();
        List<TransactionResponse> humanRelationResponses = humanRelationRecords.stream()
            .map(record -> toHumanRelationRecordResponse(
                record,
                accounts.get(record.getAccountId()),
                accounts.get(record.getFundingAccountId())
            ))
            .toList();

        return java.util.stream.Stream.of(
                expenseIncomeResponses.stream(),
                debtResponses.stream(),
                humanRelationResponses.stream()
            )
            .flatMap(Function.identity())
            .sorted(Comparator
                .comparing(TransactionResponse::getOccurredAt, Comparator.nullsLast(LocalDateTime::compareTo))
                .reversed()
                .thenComparing(
                    Comparator.comparing(TransactionResponse::getSourceId, Comparator.nullsLast(Long::compareTo)).reversed()
                ))
            .toList();
    }

    /**
     * 将 UNION 分页查询的宽行转换为响应：仅对当页数据批量补齐账户/分类信息。
     */
    private List<TransactionResponse> toMergedRowResponses(List<MergedTransactionRow> rows) {
        if (rows.isEmpty()) {
            return List.of();
        }

        Set<Long> accountIds = new java.util.HashSet<>();
        Set<Long> categoryIds = new java.util.HashSet<>();
        for (MergedTransactionRow row : rows) {
            if (row.getDisplayAccountId() != null) accountIds.add(row.getDisplayAccountId());
            if (row.getOriginAccountId() != null) accountIds.add(row.getOriginAccountId());
            if (row.getFundingAccountId() != null) accountIds.add(row.getFundingAccountId());
            if (row.getFromAccountId() != null) accountIds.add(row.getFromAccountId());
            if (row.getToAccountId() != null) accountIds.add(row.getToAccountId());
            if (row.getCategoryId() != null) categoryIds.add(row.getCategoryId());
        }
        Map<Long, AccountEntity> accounts = accountIds.isEmpty()
            ? Collections.emptyMap()
            : accountMapper.selectByIds(accountIds).stream().collect(Collectors.toMap(AccountEntity::getId, Function.identity()));
        Map<Long, CategoryEntity> categories = categoryIds.isEmpty()
            ? Collections.emptyMap()
            : categoryMapper.selectByIds(categoryIds).stream().collect(Collectors.toMap(CategoryEntity::getId, Function.identity()));

        return rows.stream()
            .map(row -> toMergedRowResponse(row, accounts, categories))
            .toList();
    }

    private TransactionResponse toMergedRowResponse(
        MergedTransactionRow row,
        Map<Long, AccountEntity> accounts,
        Map<Long, CategoryEntity> categories
    ) {
        TransactionResponse response = new TransactionResponse();
        // 仅真实流水暴露 id；聚合展示记录定位必须使用 sourceType + sourceId
        response.setId(SOURCE_TRANSACTION.equals(row.getSourceType()) ? row.getSourceId() : null);
        response.setSourceId(row.getSourceId());
        response.setSourceType(row.getSourceType());
        response.setUserId(row.getUserId());
        response.setType(row.getType());
        response.setAmount(row.getAmount());
        response.setOriginalTransactionId(row.getOriginalTransactionId());
        response.setRecoveryKind(row.getRecoveryKind());
        response.setReimbursementAmount(row.getReimbursementAmount());
        response.setCurrencyCode(row.getCurrencyCode());
        response.setPhotographyExpense(Boolean.TRUE.equals(row.getPhotographyExpense()));
        response.setPhotographyOrderId(SOURCE_TRANSACTION.equals(row.getSourceType()) ? row.getPhotographyOrderId() : null);
        response.setOccurredAt(row.getOccurredAt());
        response.setStatus(row.getStatus());
        response.setCreatedAt(row.getCreatedAt());
        response.setUpdatedAt(row.getUpdatedAt());
        response.setRemark(row.getRemark());

        AccountEntity displayAccount = row.getDisplayAccountId() == null
            ? null : accounts.get(row.getDisplayAccountId());
        AccountEntity originAccount = row.getOriginAccountId() == null
            ? null : accounts.get(row.getOriginAccountId());

        if (SOURCE_DEBT_RECORD.equals(row.getSourceType())) {
            boolean isRepayment = DEBT_RECORD_TYPE_REPAYMENT.equalsIgnoreCase(row.getRecordType());
            AccountEntity fundingAccount = row.getFundingAccountId() == null
                ? null : accounts.get(row.getFundingAccountId());
            response.setTransactionNo("DEBT-" + row.getSourceId());
            response.setAccountId(row.getDisplayAccountId());
            response.setAccountName(fundingAccount == null
                ? (originAccount == null ? null : originAccount.getName())
                : fundingAccount.getName());
            response.setCategoryName(buildDebtCategoryName(row.getDirection(), isRepayment));
            response.setCategoryIcon("债");
            response.setCategoryColor(CATEGORY_COLOR_DEBT);
            response.setTitle(buildDebtRecordTitle(originAccount, row.getDirection(), row.getRecordType()));
            return response;
        }

        if (SOURCE_HUMAN_RELATION_RECORD.equals(row.getSourceType())) {
            boolean incoming = HUMAN_RELATION_DIRECTION_INCOMING.equals(row.getDirection());
            AccountEntity fundingAccount = row.getFundingAccountId() == null
                ? null : accounts.get(row.getFundingAccountId());
            response.setTransactionNo("HUMAN-" + row.getSourceId());
            response.setAccountId(row.getDisplayAccountId());
            response.setAccountName(fundingAccount == null
                ? (originAccount == null ? null : originAccount.getName())
                : fundingAccount.getName());
            response.setCategoryName(incoming ? "人情收到" : "人情送出");
            response.setCategoryIcon("礼");
            response.setCategoryColor(CATEGORY_COLOR_HUMAN_RELATION);
            response.setTitle(buildHumanRelationRecordTitle(originAccount, row.getDirection()));
            return response;
        }

        response.setTransactionNo(row.getTransactionNo());
        response.setTitle(row.getTitle());
        response.setAccountId(row.getDisplayAccountId());
        response.setAccountName(displayAccount == null ? null : displayAccount.getName());
        CategoryEntity category = row.getCategoryId() == null ? null : categories.get(row.getCategoryId());
        response.setCategoryId(row.getCategoryId());
        response.setCategoryName(category == null ? null : category.getName());
        response.setCategoryIcon(category == null ? null : category.getIcon());
        response.setCategoryColor(category == null ? null : category.getColor());
        response.setFromAccountId(row.getFromAccountId());
        response.setFromAccountName(row.getFromAccountId() == null
            ? null
            : accounts.get(row.getFromAccountId()) == null ? null : accounts.get(row.getFromAccountId()).getName());
        response.setToAccountId(row.getToAccountId());
        response.setToAccountName(row.getToAccountId() == null
            ? null
            : accounts.get(row.getToAccountId()) == null ? null : accounts.get(row.getToAccountId()).getName());
        return response;
    }

    private List<DebtRecordEntity> loadDebtRecords(Long userId, String type, Long accountId) {
        if (StringUtils.hasText(type) && !TYPE_EXPENSE.equals(type) && !TYPE_INCOME.equals(type)) {
            return List.of();
        }

        LambdaQueryWrapper<DebtRecordEntity> wrapper = new LambdaQueryWrapper<DebtRecordEntity>()
            .eq(userId != null, DebtRecordEntity::getUserId, userId)
            .eq(accountId != null, DebtRecordEntity::getFundingAccountId, accountId)
            .eq(DebtRecordEntity::getDirection, DEBT_DIRECTION_PAYABLE)
            .eq(DebtRecordEntity::getStatus, DEBT_RECORD_ACTIVE_STATUS)
            .orderByDesc(DebtRecordEntity::getOccurredAt)
            .orderByDesc(DebtRecordEntity::getId);

        if (TYPE_INCOME.equals(type)) {
            wrapper.eq(DebtRecordEntity::getRecordType, DEBT_RECORD_TYPE_BORROW);
        } else if (TYPE_EXPENSE.equals(type)) {
            wrapper.eq(DebtRecordEntity::getRecordType, DEBT_RECORD_TYPE_REPAYMENT);
        }

        return debtRecordMapper.selectList(wrapper);
    }

    private List<DebtRecordEntity> loadDebtRecords(
        Collection<Long> userIds,
        String type,
        Long accountId,
        LocalDateTime startTime,
        LocalDateTime endTime,
        Set<Long> cashAccountIds
    ) {
        if (userIds == null || userIds.isEmpty()) {
            return List.of();
        }
        if (StringUtils.hasText(type) && !TYPE_EXPENSE.equals(type) && !TYPE_INCOME.equals(type)) {
            return List.of();
        }

        LambdaQueryWrapper<DebtRecordEntity> wrapper = new LambdaQueryWrapper<DebtRecordEntity>()
            .in(DebtRecordEntity::getUserId, userIds)
            .eq(accountId != null, DebtRecordEntity::getFundingAccountId, accountId)
            .ge(startTime != null, DebtRecordEntity::getOccurredAt, startTime)
            .lt(endTime != null, DebtRecordEntity::getOccurredAt, endTime)
            .in(cashAccountIds != null, DebtRecordEntity::getFundingAccountId, cashAccountIds)
            .eq(DebtRecordEntity::getDirection, DEBT_DIRECTION_PAYABLE)
            .eq(DebtRecordEntity::getStatus, DEBT_RECORD_ACTIVE_STATUS)
            .orderByDesc(DebtRecordEntity::getOccurredAt)
            .orderByDesc(DebtRecordEntity::getId);

        if (TYPE_INCOME.equals(type)) {
            wrapper.eq(DebtRecordEntity::getRecordType, DEBT_RECORD_TYPE_BORROW);
        } else if (TYPE_EXPENSE.equals(type)) {
            wrapper.eq(DebtRecordEntity::getRecordType, DEBT_RECORD_TYPE_REPAYMENT);
        }

        return debtRecordMapper.selectList(wrapper);
    }

    private List<HumanRelationRecordEntity> loadHumanRelationRecords(Long userId, String type, Long accountId) {
        if (StringUtils.hasText(type) && !TYPE_EXPENSE.equals(type) && !TYPE_INCOME.equals(type)) {
            return List.of();
        }

        LambdaQueryWrapper<HumanRelationRecordEntity> wrapper = new LambdaQueryWrapper<HumanRelationRecordEntity>()
            .eq(userId != null, HumanRelationRecordEntity::getUserId, userId)
            .eq(accountId != null, HumanRelationRecordEntity::getFundingAccountId, accountId)
            .eq(HumanRelationRecordEntity::getStatus, HUMAN_RELATION_RECORD_ACTIVE_STATUS)
            .orderByDesc(HumanRelationRecordEntity::getOccurredAt)
            .orderByDesc(HumanRelationRecordEntity::getId);

        if (TYPE_INCOME.equals(type)) {
            wrapper.eq(HumanRelationRecordEntity::getDirection, HUMAN_RELATION_DIRECTION_INCOMING);
        } else if (TYPE_EXPENSE.equals(type)) {
            wrapper.eq(HumanRelationRecordEntity::getDirection, HUMAN_RELATION_DIRECTION_OUTGOING);
        }

        return humanRelationRecordMapper.selectList(wrapper);
    }

    private List<HumanRelationRecordEntity> loadHumanRelationRecords(
        Collection<Long> userIds,
        String type,
        Long accountId,
        LocalDateTime startTime,
        LocalDateTime endTime,
        Set<Long> cashAccountIds
    ) {
        if (userIds == null || userIds.isEmpty()) {
            return List.of();
        }
        if (StringUtils.hasText(type) && !TYPE_EXPENSE.equals(type) && !TYPE_INCOME.equals(type)) {
            return List.of();
        }

        LambdaQueryWrapper<HumanRelationRecordEntity> wrapper = new LambdaQueryWrapper<HumanRelationRecordEntity>()
            .in(HumanRelationRecordEntity::getUserId, userIds)
            .eq(accountId != null, HumanRelationRecordEntity::getFundingAccountId, accountId)
            .ge(startTime != null, HumanRelationRecordEntity::getOccurredAt, startTime)
            .lt(endTime != null, HumanRelationRecordEntity::getOccurredAt, endTime)
            .in(cashAccountIds != null, HumanRelationRecordEntity::getFundingAccountId, cashAccountIds)
            .eq(HumanRelationRecordEntity::getStatus, HUMAN_RELATION_RECORD_ACTIVE_STATUS)
            .orderByDesc(HumanRelationRecordEntity::getOccurredAt)
            .orderByDesc(HumanRelationRecordEntity::getId);

        if (TYPE_INCOME.equals(type)) {
            wrapper.eq(HumanRelationRecordEntity::getDirection, HUMAN_RELATION_DIRECTION_INCOMING);
        } else if (TYPE_EXPENSE.equals(type)) {
            wrapper.eq(HumanRelationRecordEntity::getDirection, HUMAN_RELATION_DIRECTION_OUTGOING);
        }

        return humanRelationRecordMapper.selectList(wrapper);
    }

    private TransactionResponse toTransactionResponse(
        TransactionEntity entity,
        AccountEntity account,
        CategoryEntity category,
        AccountEntity fromAccount,
        AccountEntity toAccount
    ) {
        TransactionResponse response = new TransactionResponse();
        response.setId(entity.getId());
        response.setSourceId(entity.getId());
        response.setSourceType(SOURCE_TRANSACTION);
        response.setTransactionNo(entity.getTransactionNo());
        response.setUserId(entity.getUserId());
        response.setType(entity.getType());
        response.setAmount(entity.getAmount());
        response.setOriginalTransactionId(entity.getOriginalTransactionId());
        response.setRecoveryKind(entity.getRecoveryKind());
        response.setReimbursementAmount(entity.getReimbursementAmount());
        response.setCurrencyCode(entity.getCurrencyCode());
        response.setAccountId(entity.getAccountId());
        response.setAccountName(account == null ? null : account.getName());
        response.setCategoryId(entity.getCategoryId());
        response.setCategoryName(category == null ? null : category.getName());
        response.setCategoryIcon(category == null ? null : category.getIcon());
        response.setCategoryColor(category == null ? null : category.getColor());
        response.setPhotographyExpense(Boolean.TRUE.equals(entity.getPhotographyExpense()));
        response.setPhotographyOrderId(entity.getPhotographyOrderId());
        response.setFromAccountId(entity.getFromAccountId());
        response.setFromAccountName(fromAccount == null ? null : fromAccount.getName());
        response.setToAccountId(entity.getToAccountId());
        response.setToAccountName(toAccount == null ? null : toAccount.getName());
        response.setTitle(entity.getTitle());
        response.setRemark(entity.getRemark());
        response.setOccurredAt(entity.getOccurredAt());
        response.setStatus(entity.getStatus());
        response.setCreatedAt(entity.getCreatedAt());
        response.setUpdatedAt(entity.getUpdatedAt());
        return response;
    }

    private TransactionResponse toDebtRecordResponse(
        DebtRecordEntity entity,
        AccountEntity debtAccount,
        AccountEntity fundingAccount
    ) {
        TransactionResponse response = new TransactionResponse();
        // 非 transaction 来源不提供合成 id：前端定位记录必须使用 sourceType + sourceId，
        // 避免负数/偏移 id 被误当作流水 id 传给 DELETE /finance/transactions/{id}
        response.setId(null);
        response.setSourceId(entity.getId());
        response.setSourceType(SOURCE_DEBT_RECORD);
        response.setTransactionNo("DEBT-" + entity.getId());
        response.setUserId(entity.getUserId());
        boolean isRepayment = DEBT_RECORD_TYPE_REPAYMENT.equalsIgnoreCase(entity.getRecordType());
        response.setType(resolveDebtTransactionType(entity.getDirection(), isRepayment));
        response.setAmount(entity.getAmount());
        response.setCurrencyCode(entity.getCurrencyCode());
        response.setAccountId(fundingAccount == null ? entity.getAccountId() : fundingAccount.getId());
        response.setAccountName(fundingAccount == null ? (debtAccount == null ? null : debtAccount.getName()) : fundingAccount.getName());
        response.setCategoryId(null);
        response.setCategoryName(buildDebtCategoryName(entity.getDirection(), isRepayment));
        response.setCategoryIcon("债");
        response.setCategoryColor(CATEGORY_COLOR_DEBT);
        response.setTitle(buildDebtRecordTitle(debtAccount, entity));
        response.setRemark(entity.getRemark());
        response.setOccurredAt(entity.getOccurredAt());
        response.setStatus(entity.getStatus());
        response.setCreatedAt(entity.getCreatedAt());
        response.setUpdatedAt(entity.getUpdatedAt());
        return response;
    }

    private String buildDebtRecordTitle(AccountEntity account, DebtRecordEntity entity) {
        return buildDebtRecordTitle(account, entity.getDirection(), entity.getRecordType());
    }

    private String buildDebtRecordTitle(AccountEntity account, String direction, String recordType) {
        String accountName = account == null ? "债务账户" : account.getName();
        boolean isRepayment = DEBT_RECORD_TYPE_REPAYMENT.equalsIgnoreCase(recordType);
        String directionLabel = buildDebtActionLabel(direction, isRepayment);
        return accountName + " · " + directionLabel;
    }

    private String resolveDebtTransactionType(String direction, boolean isRepayment) {
        if (DEBT_DIRECTION_RECEIVABLE.equals(direction)) {
            return isRepayment ? TYPE_INCOME : TYPE_EXPENSE;
        }
        return isRepayment ? TYPE_EXPENSE : TYPE_INCOME;
    }

    private String buildDebtCategoryName(String direction, boolean isRepayment) {
        if (DEBT_DIRECTION_RECEIVABLE.equals(direction)) {
            return isRepayment ? "债务收款" : "债务借出";
        }
        return isRepayment ? "债务还款" : "债务借入";
    }

    private String buildDebtActionLabel(String direction, boolean isRepayment) {
        if (DEBT_DIRECTION_RECEIVABLE.equals(direction)) {
            return isRepayment ? "收款" : "借出";
        }
        return isRepayment ? "还款" : "借入";
    }

    private TransactionResponse toHumanRelationRecordResponse(
        HumanRelationRecordEntity entity,
        AccountEntity humanRelationAccount,
        AccountEntity fundingAccount
    ) {
        TransactionResponse response = new TransactionResponse();
        // 同上：非 transaction 来源不提供合成 id
        response.setId(null);
        response.setSourceId(entity.getId());
        response.setSourceType(SOURCE_HUMAN_RELATION_RECORD);
        response.setTransactionNo("HUMAN-" + entity.getId());
        response.setUserId(entity.getUserId());
        response.setType(HUMAN_RELATION_DIRECTION_INCOMING.equals(entity.getDirection()) ? TYPE_INCOME : TYPE_EXPENSE);
        response.setAmount(entity.getAmount());
        response.setCurrencyCode(entity.getCurrencyCode());
        response.setAccountId(fundingAccount == null ? entity.getAccountId() : fundingAccount.getId());
        response.setAccountName(fundingAccount == null
            ? (humanRelationAccount == null ? null : humanRelationAccount.getName())
            : fundingAccount.getName());
        response.setCategoryId(null);
        response.setCategoryName(HUMAN_RELATION_DIRECTION_INCOMING.equals(entity.getDirection()) ? "人情收到" : "人情送出");
        response.setCategoryIcon("礼");
        response.setCategoryColor(CATEGORY_COLOR_HUMAN_RELATION);
        response.setTitle(buildHumanRelationRecordTitle(humanRelationAccount, entity));
        response.setRemark(entity.getRemark());
        response.setOccurredAt(entity.getOccurredAt());
        response.setStatus(entity.getStatus());
        response.setCreatedAt(entity.getCreatedAt());
        response.setUpdatedAt(entity.getUpdatedAt());
        return response;
    }

    private String buildHumanRelationRecordTitle(AccountEntity account, HumanRelationRecordEntity entity) {
        return buildHumanRelationRecordTitle(account, entity.getDirection());
    }

    private String buildHumanRelationRecordTitle(AccountEntity account, String direction) {
        String accountName = account == null ? "人情账户" : account.getName();
        String directionLabel = HUMAN_RELATION_DIRECTION_INCOMING.equals(direction) ? "收到" : "送出";
        return accountName + " · " + directionLabel;
    }

    private Set<Long> loadCashAccountIds(Long userId) {
        AccountTypeEntity cashAccountType = accountTypeMapper.selectOne(new LambdaQueryWrapper<AccountTypeEntity>()
            .eq(AccountTypeEntity::getCode, CASH_ACCOUNT_TYPE_CODE)
            .last("LIMIT 1"));
        if (cashAccountType == null) {
            return Set.of();
        }

        return accountMapper.selectList(new LambdaQueryWrapper<AccountEntity>()
                .eq(AccountEntity::getUserId, userId)
                .eq(AccountEntity::getAccountTypeId, cashAccountType.getId())
                .eq(AccountEntity::getStatus, ACTIVE_ACCOUNT_STATUS))
            .stream()
            .map(AccountEntity::getId)
            .collect(Collectors.toSet());
    }

    private Set<Long> loadCashAccountIds(Collection<Long> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            return Set.of();
        }

        AccountTypeEntity cashAccountType = accountTypeMapper.selectOne(new LambdaQueryWrapper<AccountTypeEntity>()
            .eq(AccountTypeEntity::getCode, CASH_ACCOUNT_TYPE_CODE)
            .last("LIMIT 1"));
        if (cashAccountType == null) {
            return Set.of();
        }

        return accountMapper.selectList(new LambdaQueryWrapper<AccountEntity>()
                .in(AccountEntity::getUserId, userIds)
                .eq(AccountEntity::getAccountTypeId, cashAccountType.getId())
                .eq(AccountEntity::getStatus, ACTIVE_ACCOUNT_STATUS))
            .stream()
            .map(AccountEntity::getId)
            .collect(Collectors.toSet());
    }

    private List<TransactionResponse> filterTransactionsByMonth(List<TransactionResponse> transactions, YearMonth month) {
        LocalDateTime startTime = month.atDay(1).atStartOfDay();
        LocalDateTime endTime = month.plusMonths(1).atDay(1).atStartOfDay();
        return transactions.stream()
            .filter(transaction -> transaction.getOccurredAt() != null)
            .filter(transaction -> !transaction.getOccurredAt().isBefore(startTime) && transaction.getOccurredAt().isBefore(endTime))
            .sorted(transactionComparator())
            .toList();
    }

    private List<TransactionResponse> filterTransactionsByYear(List<TransactionResponse> transactions, int year) {
        LocalDateTime startTime = LocalDate.of(year, 1, 1).atStartOfDay();
        LocalDateTime endTime = LocalDate.of(year + 1, 1, 1).atStartOfDay();
        return transactions.stream()
            .filter(transaction -> transaction.getOccurredAt() != null)
            .filter(transaction -> !transaction.getOccurredAt().isBefore(startTime) && transaction.getOccurredAt().isBefore(endTime))
            .sorted(transactionComparator())
            .toList();
    }

    private TransactionAnalysisSummaryResponse buildSummary(List<TransactionResponse> transactions) {
        BigDecimal income = sumAmounts(transactions, TYPE_INCOME);
        BigDecimal expense = sumAmounts(transactions, TYPE_EXPENSE);

        TransactionAnalysisSummaryResponse response = new TransactionAnalysisSummaryResponse();
        response.setIncome(income);
        response.setExpense(expense);
        response.setSurplus(income.subtract(expense).setScale(2, RoundingMode.HALF_UP));
        response.setIncomeCount((int) transactions.stream().filter(transaction -> TYPE_INCOME.equals(transaction.getType())).count());
        response.setExpenseCount((int) transactions.stream().filter(transaction -> TYPE_EXPENSE.equals(transaction.getType())).count());
        response.setTransactionCount(transactions.size());
        return response;
    }

    private List<TransactionAnalysisCategoryBreakdownResponse> buildBreakdown(List<TransactionResponse> transactions, String type) {
        List<TransactionResponse> filteredTransactions = transactions.stream()
            .filter(transaction -> type.equals(transaction.getType()))
            .toList();
        Map<String, BreakdownAccumulator> accumulatorMap = new LinkedHashMap<>();
        for (TransactionResponse transaction : filteredTransactions) {
            String key = transaction.getCategoryId() == null
                ? String.valueOf(transaction.getSourceType()) + ":" + String.valueOf(transaction.getCategoryName())
                : "category:" + transaction.getCategoryId();
            BreakdownAccumulator accumulator = accumulatorMap.computeIfAbsent(key, ignored -> new BreakdownAccumulator(
                transaction.getCategoryId(),
                defaultCategoryName(transaction),
                StringUtils.hasText(transaction.getCategoryIcon()) ? transaction.getCategoryIcon() : "账",
                resolveCategoryColor(transaction)
            ));
            accumulator.amount = accumulator.amount.add(safeAmount(transaction));
            accumulator.transactionCount += 1;
        }

        BigDecimal positiveTotal = accumulatorMap.values().stream().map(item -> item.amount.max(BigDecimal.ZERO))
            .reduce(BigDecimal.ZERO, BigDecimal::add);
        return accumulatorMap.values().stream()
            .sorted(Comparator.comparing((BreakdownAccumulator item) -> item.amount).reversed())
            .map(item -> {
                TransactionAnalysisCategoryBreakdownResponse response = new TransactionAnalysisCategoryBreakdownResponse();
                response.setCategoryId(item.categoryId);
                response.setCategoryName(item.categoryName);
                response.setCategoryIcon(item.categoryIcon);
                response.setCategoryColor(item.categoryColor);
                response.setAmount(item.amount.setScale(2, RoundingMode.HALF_UP));
                response.setPercent(positiveTotal.signum() == 0 ? BigDecimal.ZERO : item.amount.max(BigDecimal.ZERO).multiply(BigDecimal.valueOf(100))
                    .divide(positiveTotal, 2, RoundingMode.HALF_UP));
                response.setTransactionCount(item.transactionCount);
                return response;
            })
            .toList();
    }

    private List<TransactionAnalysisTrendPointResponse> buildMonthTrendPoints(YearMonth month, List<TransactionResponse> transactions) {
        Map<LocalDate, List<TransactionResponse>> groupedTransactions = transactions.stream()
            .collect(Collectors.groupingBy(transaction -> transaction.getOccurredAt().toLocalDate()));
        return java.util.stream.IntStream.rangeClosed(1, month.lengthOfMonth())
            .mapToObj(day -> {
                LocalDate currentDate = month.atDay(day);
                List<TransactionResponse> currentTransactions = groupedTransactions.getOrDefault(currentDate, List.of());
                TransactionAnalysisTrendPointResponse response = new TransactionAnalysisTrendPointResponse();
                response.setKey(currentDate.toString());
                response.setLabel(String.valueOf(day));
                response.setIncome(sumAmounts(currentTransactions, TYPE_INCOME));
                response.setExpense(sumAmounts(currentTransactions, TYPE_EXPENSE));
                response.setSurplus(response.getIncome().subtract(response.getExpense()).setScale(2, RoundingMode.HALF_UP));
                return response;
            })
            .toList();
    }

    private List<TransactionAnalysisTrendPointResponse> buildYearTrendPoints(int year, List<TransactionResponse> transactions) {
        Map<YearMonth, List<TransactionResponse>> groupedTransactions = transactions.stream()
            .collect(Collectors.groupingBy(transaction -> YearMonth.from(transaction.getOccurredAt())));
        return java.util.stream.IntStream.rangeClosed(1, 12)
            .mapToObj(month -> {
                YearMonth currentMonth = YearMonth.of(year, month);
                List<TransactionResponse> currentTransactions = groupedTransactions.getOrDefault(currentMonth, List.of());
                TransactionAnalysisTrendPointResponse response = new TransactionAnalysisTrendPointResponse();
                response.setKey(currentMonth.toString());
                response.setLabel(month + "月");
                response.setIncome(sumAmounts(currentTransactions, TYPE_INCOME));
                response.setExpense(sumAmounts(currentTransactions, TYPE_EXPENSE));
                response.setSurplus(response.getIncome().subtract(response.getExpense()).setScale(2, RoundingMode.HALF_UP));
                return response;
            })
            .toList();
    }

    private List<TransactionAnalysisPeriodSummaryResponse> buildMonthPeriodSummaries(YearMonth month, List<TransactionResponse> transactions) {
        Map<LocalDate, List<TransactionResponse>> groupedTransactions = transactions.stream()
            .collect(Collectors.groupingBy(transaction -> transaction.getOccurredAt().toLocalDate()));
        return java.util.stream.IntStream.rangeClosed(1, month.lengthOfMonth())
            .mapToObj(day -> buildPeriodSummary(
                month.atDay(day).toString(),
                String.valueOf(day),
                groupedTransactions.getOrDefault(month.atDay(day), List.of())
            ))
            .toList();
    }

    private List<TransactionAnalysisPeriodSummaryResponse> buildYearPeriodSummaries(int year, List<TransactionResponse> transactions) {
        Map<YearMonth, List<TransactionResponse>> groupedTransactions = transactions.stream()
            .collect(Collectors.groupingBy(transaction -> YearMonth.from(transaction.getOccurredAt())));
        return java.util.stream.IntStream.rangeClosed(1, 12)
            .mapToObj(month -> {
                YearMonth currentMonth = YearMonth.of(year, month);
                return buildPeriodSummary(currentMonth.toString(), month + "月", groupedTransactions.getOrDefault(currentMonth, List.of()));
            })
            .toList();
    }

    private TransactionAnalysisPeriodSummaryResponse buildPeriodSummary(
        String key,
        String label,
        List<TransactionResponse> transactions
    ) {
        List<TransactionResponse> sortedTransactions = transactions.stream()
            .sorted(transactionComparator())
            .toList();
        BigDecimal income = sumAmounts(sortedTransactions, TYPE_INCOME);
        BigDecimal expense = sumAmounts(sortedTransactions, TYPE_EXPENSE);

        TransactionAnalysisPeriodSummaryResponse response = new TransactionAnalysisPeriodSummaryResponse();
        response.setKey(key);
        response.setLabel(label);
        response.setIncome(income);
        response.setExpense(expense);
        response.setSurplus(income.subtract(expense).setScale(2, RoundingMode.HALF_UP));
        response.setTransactionCount(sortedTransactions.size());
        response.setTransactions(sortedTransactions);
        return response;
    }

    private BigDecimal sumAmounts(List<TransactionResponse> transactions, String type) {
        return transactions.stream()
            .filter(transaction -> type.equals(transaction.getType()))
            .map(this::safeAmount)
            .reduce(BigDecimal.ZERO, BigDecimal::add)
            .setScale(2, RoundingMode.HALF_UP);
    }

    private BigDecimal safeAmount(TransactionResponse transaction) {
        return transaction.getAmount() == null ? BigDecimal.ZERO : transaction.getAmount();
    }

    private String defaultCategoryName(TransactionResponse transaction) {
        if (StringUtils.hasText(transaction.getCategoryName())) {
            return transaction.getCategoryName();
        }
        return TYPE_INCOME.equals(transaction.getType()) ? "收入" : "支出";
    }

    private String resolveCategoryColor(TransactionResponse transaction) {
        if (StringUtils.hasText(transaction.getCategoryColor())) {
            return transaction.getCategoryColor();
        }
        if (SOURCE_DEBT_RECORD.equals(transaction.getSourceType())) {
            return CATEGORY_COLOR_DEBT;
        }
        if (SOURCE_HUMAN_RELATION_RECORD.equals(transaction.getSourceType())) {
            return CATEGORY_COLOR_HUMAN_RELATION;
        }
        return TYPE_INCOME.equals(transaction.getType()) ? CATEGORY_COLOR_INCOME : CATEGORY_COLOR_EXPENSE;
    }

    private Comparator<TransactionResponse> transactionComparator() {
        return Comparator
            .comparing(TransactionResponse::getOccurredAt, Comparator.nullsLast(LocalDateTime::compareTo))
            .reversed()
            .thenComparing(
                Comparator.comparing(TransactionResponse::getSourceId, Comparator.nullsLast(Long::compareTo)).reversed()
            );
    }

    private static class BreakdownAccumulator {

        private final Long categoryId;
        private final String categoryName;
        private final String categoryIcon;
        private final String categoryColor;
        private BigDecimal amount = BigDecimal.ZERO;
        private int transactionCount = 0;

        private BreakdownAccumulator(Long categoryId, String categoryName, String categoryIcon, String categoryColor) {
            this.categoryId = categoryId;
            this.categoryName = categoryName;
            this.categoryIcon = categoryIcon;
            this.categoryColor = categoryColor;
        }
    }
}
