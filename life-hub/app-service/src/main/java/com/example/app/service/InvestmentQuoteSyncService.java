package com.example.app.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.app.client.MarketQuoteClient;
import com.example.app.entity.InvestmentPositionEntity;
import com.example.app.entity.InvestmentPriceQuoteEntity;
import com.example.app.entity.InvestmentProductEntity;
import com.example.app.mapper.InvestmentPriceQuoteMapper;
import com.example.app.mapper.InvestmentProductMapper;
import com.example.common.util.KeyedTtlCache;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Collection;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

import static com.example.app.service.InvestmentCalcUtils.*;

/**
 * 投资行情抓取域服务：基金净值/股票快照抓取落库、结算报价查询、行情中心网关。
 * 自 InvestmentService 拆出；快照 record 为同包顶层类型，主服务零前缀引用。
 */
@Service
public class InvestmentQuoteSyncService {

    private static final Logger log = LoggerFactory.getLogger(InvestmentQuoteSyncService.class);

    // 与 InvestmentService 中同名常量保持一致（行情域专用副本）
    private static final String FUND_QUOTE_SOURCE = "EASTMONEY_FUND_DAILY";
    private static final String STOCK_QUOTE_SOURCE = "TENCENT_STOCK_LATEST";
    private static final LocalTime FUND_CONFIRM_READY_TIME = LocalTime.of(9, 5);
    /** 交易日该时刻之后抓到的净值仍滞后于当日，视为数据源未更新（新浪通道常晚于 21:30 发布当日净值） */
    private static final LocalTime FUND_NAV_EXPECTED_TIME = LocalTime.of(19, 0);

    // 基金估值缓存：估值盘中为分钟级更新，30s TTL 足够新鲜；失败降级 60s 内回吐旧值（或负缓存），
    // 避免预测页/详情页高频回源打挂行情中心（KeyedTtlCache 自带 single-flight 串行）
    private final KeyedTtlCache<String, JsonNode> fundEstimateCache =
        new KeyedTtlCache<>(30_000L, 60_000L, 512);

    private final InvestmentPriceQuoteMapper priceQuoteMapper;
    private final InvestmentProductMapper productMapper;
    private final MarketQuoteClient marketQuoteClient;
    private final MarketCalendarService marketCalendarService;
    private final ObjectMapper objectMapper;

    public InvestmentQuoteSyncService(
        InvestmentPriceQuoteMapper priceQuoteMapper,
        InvestmentProductMapper productMapper,
        MarketQuoteClient marketQuoteClient,
        MarketCalendarService marketCalendarService,
        ObjectMapper objectMapper
    ) {
        this.priceQuoteMapper = priceQuoteMapper;
        this.productMapper = productMapper;
        this.marketQuoteClient = marketQuoteClient;
        this.marketCalendarService = marketCalendarService;
        this.objectMapper = objectMapper;
    }

    record FundQuoteSnapshot(
        LocalDate quoteDate,
        BigDecimal latestPrice,
        BigDecimal preClosePrice,
        LocalDateTime syncedAt
    ) {
    }

    record StockQuoteSnapshot(
        LocalDate quoteDate,
        BigDecimal latestPrice,
        BigDecimal preClosePrice,
        LocalDateTime syncedAt
    ) {
    }

    // ---------- static 工具 ----------

        public static boolean isFundConfirmationReady(LocalDate expectedConfirmDate, LocalDateTime settlementDateTime) {
        if (expectedConfirmDate == null) {
            return false;
        }
        LocalDateTime effectiveSettlementDateTime = settlementDateTime == null ? LocalDateTime.now() : settlementDateTime;
        return !effectiveSettlementDateTime.isBefore(expectedConfirmDate.atTime(FUND_CONFIRM_READY_TIME));
    }

        public static String toTencentSymbol(String code, String exchangeCode) {
        if ("SSE".equals(exchangeCode)) {
            return "sh" + code;
        }
        if ("SZSE".equals(exchangeCode)) {
            return "sz" + code;
        }
        return code.startsWith("6") ? "sh" + code : "sz" + code;
    }

    // ---------- 抓取落库 ----------

        public FundQuoteSnapshot fetchAndSaveLatestFundQuote(InvestmentProductEntity product,
        Map<Long, FundQuoteSnapshot> sharedFundQuotes) {
        if (sharedFundQuotes != null) {
            FundQuoteSnapshot cached = sharedFundQuotes.get(product.getId());
            if (cached != null) {
                return cached;
            }
        }

        JsonNode baseInfo = fetchFundBaseInfo(product.getSymbol()).path("Datas");
        syncFundType(product, baseInfo);
        BigDecimal latestPrice = safeDecimal(baseInfo.path("DWJZ").asText(null));
        LocalDate quoteDate = safeDate(baseInfo.path("FSRQ").asText(null));
        if (latestPrice == null || quoteDate == null) {
            log.warn("基金净值同步跳过：symbol={} 未返回有效净值或净值日期", product.getSymbol());
            return null;
        }
        warnIfFundNavStale(product.getSymbol(), quoteDate);

        InvestmentPriceQuoteEntity existingQuote = priceQuoteMapper.selectOne(new LambdaQueryWrapper<InvestmentPriceQuoteEntity>()
            .eq(InvestmentPriceQuoteEntity::getProductId, product.getId())
            .eq(InvestmentPriceQuoteEntity::getQuoteDate, quoteDate)
            .last("LIMIT 1"));
        InvestmentPriceQuoteEntity previousQuote = priceQuoteMapper.selectOne(new LambdaQueryWrapper<InvestmentPriceQuoteEntity>()
            .eq(InvestmentPriceQuoteEntity::getProductId, product.getId())
            .lt(InvestmentPriceQuoteEntity::getQuoteDate, quoteDate)
            .orderByDesc(InvestmentPriceQuoteEntity::getQuoteDate)
            .last("LIMIT 1"));

        BigDecimal changeRate = safeDecimal(baseInfo.path("RZDF").asText(null));
        BigDecimal preClosePrice = resolveFundPreClose(existingQuote, previousQuote, latestPrice, changeRate);
        BigDecimal changeAmount = preClosePrice == null
            ? BigDecimal.ZERO.setScale(6, RoundingMode.HALF_UP)
            : latestPrice.subtract(preClosePrice).setScale(6, RoundingMode.HALF_UP);
        BigDecimal normalizedChangeRate = changeRate != null
            ? changeRate.setScale(4, RoundingMode.HALF_UP)
            : rate(changeAmount, preClosePrice);
        LocalDateTime syncedAt = LocalDateTime.now();

        saveFundQuote(product.getId(), existingQuote, quoteDate, syncedAt, latestPrice, preClosePrice, changeAmount, normalizedChangeRate);
        FundQuoteSnapshot snapshot = new FundQuoteSnapshot(quoteDate, latestPrice, preClosePrice, syncedAt);
        if (sharedFundQuotes != null) {
            sharedFundQuotes.put(product.getId(), snapshot);
        }
        return snapshot;
    }

        public StockQuoteSnapshot fetchAndSaveLatestStockQuote(InvestmentProductEntity product) {
        String symbol = toTencentSymbol(product.getSymbol(), product.getExchangeCode());
        JsonNode quote = fetchTencentQuoteFields(symbol);
        BigDecimal latestPrice = safeDecimal(quote.path("price").asText(null));
        BigDecimal preClosePrice = safeDecimal(quote.path("prevClose").asText(null));
        if (latestPrice == null || latestPrice.compareTo(BigDecimal.ZERO) <= 0) {
            log.warn("股票行情同步跳过：symbol={} 未返回有效最新价", product.getSymbol());
            return null;
        }

        LocalDate quoteDate = resolveStockQuoteDate(quote.path("timeRaw").asText(null));
        if (quoteDate == null) {
            quoteDate = LocalDate.now();
        }
        LocalDateTime syncedAt = LocalDateTime.now();
        BigDecimal normalizedPreClosePrice = preClosePrice != null && preClosePrice.compareTo(BigDecimal.ZERO) > 0
            ? preClosePrice.setScale(6, RoundingMode.HALF_UP)
            : null;
        BigDecimal changeAmount = normalizedPreClosePrice == null
            ? BigDecimal.ZERO.setScale(6, RoundingMode.HALF_UP)
            : latestPrice.subtract(normalizedPreClosePrice).setScale(6, RoundingMode.HALF_UP);
        BigDecimal changeRate = rate(changeAmount, normalizedPreClosePrice);

        InvestmentPriceQuoteEntity existingQuote = priceQuoteMapper.selectOne(new LambdaQueryWrapper<InvestmentPriceQuoteEntity>()
            .eq(InvestmentPriceQuoteEntity::getProductId, product.getId())
            .eq(InvestmentPriceQuoteEntity::getQuoteDate, quoteDate)
            .last("LIMIT 1"));

        saveStockQuote(
            product.getId(),
            existingQuote,
            quoteDate,
            syncedAt,
            safeDecimal(quote.path("open").asText(null)),
            safeDecimal(quote.path("high").asText(null)),
            safeDecimal(quote.path("low").asText(null)),
            latestPrice,
            normalizedPreClosePrice,
            changeAmount,
            changeRate
        );
        return new StockQuoteSnapshot(quoteDate, latestPrice, normalizedPreClosePrice, syncedAt);
    }

        private void saveFundQuote(
        Long productId,
        InvestmentPriceQuoteEntity existingQuote,
        LocalDate quoteDate,
        LocalDateTime syncedAt,
        BigDecimal latestPrice,
        BigDecimal preClosePrice,
        BigDecimal changeAmount,
        BigDecimal changeRate
    ) {
        InvestmentPriceQuoteEntity quote = existingQuote == null ? new InvestmentPriceQuoteEntity() : existingQuote;
        quote.setProductId(productId);
        quote.setQuoteDate(quoteDate);
        quote.setQuoteTime(syncedAt);
        quote.setClosePrice(latestPrice.setScale(6, RoundingMode.HALF_UP));
        quote.setLatestPrice(latestPrice.setScale(6, RoundingMode.HALF_UP));
        quote.setPreClosePrice(preClosePrice == null ? null : preClosePrice.setScale(6, RoundingMode.HALF_UP));
        quote.setChangeAmount(changeAmount.setScale(6, RoundingMode.HALF_UP));
        quote.setChangeRate(changeRate.setScale(4, RoundingMode.HALF_UP));
        quote.setSource(FUND_QUOTE_SOURCE);
        if (existingQuote == null) {
            priceQuoteMapper.insert(quote);
        } else {
            priceQuoteMapper.updateById(quote);
        }
    }

        private void saveStockQuote(
        Long productId,
        InvestmentPriceQuoteEntity existingQuote,
        LocalDate quoteDate,
        LocalDateTime syncedAt,
        BigDecimal openPrice,
        BigDecimal highPrice,
        BigDecimal lowPrice,
        BigDecimal latestPrice,
        BigDecimal preClosePrice,
        BigDecimal changeAmount,
        BigDecimal changeRate
    ) {
        InvestmentPriceQuoteEntity quote = existingQuote == null ? new InvestmentPriceQuoteEntity() : existingQuote;
        quote.setProductId(productId);
        quote.setQuoteDate(quoteDate);
        quote.setQuoteTime(syncedAt);
        quote.setOpenPrice(scaleStockQuoteValue(openPrice));
        quote.setHighPrice(scaleStockQuoteValue(highPrice));
        quote.setLowPrice(scaleStockQuoteValue(lowPrice));
        quote.setClosePrice(latestPrice.setScale(6, RoundingMode.HALF_UP));
        quote.setLatestPrice(latestPrice.setScale(6, RoundingMode.HALF_UP));
        quote.setPreClosePrice(preClosePrice == null ? null : preClosePrice.setScale(6, RoundingMode.HALF_UP));
        quote.setChangeAmount(changeAmount.setScale(6, RoundingMode.HALF_UP));
        quote.setChangeRate(changeRate.setScale(4, RoundingMode.HALF_UP));
        quote.setSource(STOCK_QUOTE_SOURCE);
        if (existingQuote == null) {
            priceQuoteMapper.insert(quote);
        } else {
            priceQuoteMapper.updateById(quote);
        }
    }

    /** 校验抓回的净值日期是否覆盖今日：交易日收盘发布窗口后仍返回历史净值 = 数据源尚未更新，留痕告警 */
    private void warnIfFundNavStale(String symbol, LocalDate quoteDate) {
        LocalDate today = LocalDate.now();
        if (quoteDate.isBefore(today)
            && marketCalendarService.isTradingDay(today)
            && LocalTime.now().isAfter(FUND_NAV_EXPECTED_TIME)) {
            log.warn("基金净值未覆盖今日，数据源可能尚未更新当日净值：symbol={}, quoteDate={}, 当日净值应晚于{}发布",
                symbol, quoteDate, FUND_NAV_EXPECTED_TIME);
        }
    }

    // ---------- 行情应用与结算报价 ----------

        public void applyFundQuoteToPosition(
        InvestmentPositionEntity position,
        BigDecimal latestPrice,
        BigDecimal preClosePrice,
        LocalDateTime syncedAt
    ) {
        BigDecimal holdingQuantity = defaultZero(position.getHoldingQuantity()).setScale(6, RoundingMode.HALF_UP);
        BigDecimal costAmount = defaultZero(position.getCostAmount()).setScale(2, RoundingMode.HALF_UP);
        BigDecimal marketValue = holdingQuantity.multiply(latestPrice).setScale(2, RoundingMode.HALF_UP);
        BigDecimal previousMarketValue = preClosePrice == null
            ? BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP)
            : holdingQuantity.multiply(preClosePrice).setScale(2, RoundingMode.HALF_UP);
        BigDecimal dayProfit = preClosePrice == null
            ? BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP)
            : marketValue.subtract(previousMarketValue).setScale(2, RoundingMode.HALF_UP);
        BigDecimal holdingProfit = marketValue.subtract(costAmount).setScale(2, RoundingMode.HALF_UP);

        position.setCurrentPrice(latestPrice.setScale(4, RoundingMode.HALF_UP));
        position.setMarketValue(marketValue);
        position.setDayProfit(dayProfit);
        position.setDayProfitRate(rate(dayProfit, previousMarketValue));
        position.setHoldingProfit(holdingProfit);
        position.setHoldingProfitRate(rate(holdingProfit, costAmount));
        position.setCumulativeProfit(cumulativeProfitOf(position));
        position.setCumulativeProfitRate(rate(cumulativeProfitOf(position), investedBaseOf(position)));
        position.setLastSyncedAt(syncedAt);
    }

        public void applyStockQuoteToPosition(
        InvestmentPositionEntity position,
        BigDecimal latestPrice,
        BigDecimal preClosePrice,
        LocalDateTime syncedAt
    ) {
        BigDecimal holdingQuantity = defaultZero(position.getHoldingQuantity()).setScale(6, RoundingMode.HALF_UP);
        BigDecimal costAmount = defaultZero(position.getCostAmount()).setScale(2, RoundingMode.HALF_UP);
        BigDecimal marketValue = holdingQuantity.multiply(latestPrice).setScale(2, RoundingMode.HALF_UP);
        BigDecimal previousMarketValue = preClosePrice == null
            ? BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP)
            : holdingQuantity.multiply(preClosePrice).setScale(2, RoundingMode.HALF_UP);
        BigDecimal dayProfit = preClosePrice == null
            ? BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP)
            : marketValue.subtract(previousMarketValue).setScale(2, RoundingMode.HALF_UP);
        BigDecimal holdingProfit = marketValue.subtract(costAmount).setScale(2, RoundingMode.HALF_UP);

        position.setCurrentPrice(latestPrice.setScale(4, RoundingMode.HALF_UP));
        position.setMarketValue(marketValue);
        position.setDayProfit(dayProfit);
        position.setDayProfitRate(rate(dayProfit, previousMarketValue));
        position.setHoldingProfit(holdingProfit);
        position.setHoldingProfitRate(rate(holdingProfit, costAmount));
        position.setCumulativeProfit(cumulativeProfitOf(position));
        position.setCumulativeProfitRate(rate(cumulativeProfitOf(position), investedBaseOf(position)));
        position.setLastSyncedAt(syncedAt);
    }

        public void updatePendingFundPositionSnapshot(
        InvestmentPositionEntity position,
        BigDecimal latestPrice,
        LocalDateTime syncedAt
    ) {
        position.setCurrentPrice(defaultZero(latestPrice).setScale(4, RoundingMode.HALF_UP));
        position.setDayProfit(BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP));
        position.setDayProfitRate(BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP));
        position.setHoldingProfit(BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP));
        position.setHoldingProfitRate(BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP));
        position.setMarketValue(BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP));
        position.setCumulativeProfit(realizedProfitOf(position));
        position.setCumulativeProfitRate(rate(realizedProfitOf(position), investedBaseOf(position)));
        position.setLastSyncedAt(syncedAt);
    }

        public InvestmentPriceQuoteEntity findLatestQuoteByProductId(Long productId) {
        if (productId == null) {
            return null;
        }
        return priceQuoteMapper.selectOne(new LambdaQueryWrapper<InvestmentPriceQuoteEntity>()
            .eq(InvestmentPriceQuoteEntity::getProductId, productId)
            .orderByDesc(InvestmentPriceQuoteEntity::getQuoteDate)
            .orderByDesc(InvestmentPriceQuoteEntity::getQuoteTime)
            .last("LIMIT 1"));
    }

        /**
     * 批量查询各产品的最新行情/净值归属日期。用于当日盈亏可见性判断：
     * 同步任务跑过不代表当日净值已发布，必须以净值归属日期为准。
     */
    public Map<Long, LocalDate> findLatestQuoteDatesByProductIds(Collection<Long> productIds) {
        if (productIds == null || productIds.isEmpty()) {
            return Map.of();
        }
        // 按 quote_date 降序取全量快照，首个出现的即是该产品的最新净值日期
        return priceQuoteMapper.selectList(new LambdaQueryWrapper<InvestmentPriceQuoteEntity>()
                .in(InvestmentPriceQuoteEntity::getProductId, productIds)
                .orderByDesc(InvestmentPriceQuoteEntity::getQuoteDate))
            .stream()
            .collect(Collectors.toMap(
                InvestmentPriceQuoteEntity::getProductId,
                InvestmentPriceQuoteEntity::getQuoteDate,
                (first, second) -> first));
    }

    public InvestmentPriceQuoteEntity findSettlementQuoteByProductAndDate(Long productId, LocalDate quoteDate) {
        if (productId == null || quoteDate == null) {
            return null;
        }
        return priceQuoteMapper.selectOne(new LambdaQueryWrapper<InvestmentPriceQuoteEntity>()
            .eq(InvestmentPriceQuoteEntity::getProductId, productId)
            .ge(InvestmentPriceQuoteEntity::getQuoteDate, quoteDate)
            .orderByAsc(InvestmentPriceQuoteEntity::getQuoteDate)
            .last("LIMIT 1"));
    }

        public BigDecimal resolveConfirmedFundPrice(InvestmentPriceQuoteEntity appliedQuote) {
        return defaultZero(
            appliedQuote == null
                ? null
                : (appliedQuote.getClosePrice() != null ? appliedQuote.getClosePrice() : appliedQuote.getLatestPrice())
        ).setScale(6, RoundingMode.HALF_UP);
    }

        private BigDecimal resolveFundPreClose(
        InvestmentPriceQuoteEntity existingQuote,
        InvestmentPriceQuoteEntity previousQuote,
        BigDecimal latestPrice,
        BigDecimal changeRate
    ) {
        if (existingQuote != null && existingQuote.getPreClosePrice() != null) {
            return existingQuote.getPreClosePrice().setScale(6, RoundingMode.HALF_UP);
        }
        if (previousQuote != null) {
            BigDecimal previousPrice = previousQuote.getClosePrice() != null
                ? previousQuote.getClosePrice()
                : previousQuote.getLatestPrice();
            if (previousPrice != null) {
                return previousPrice.setScale(6, RoundingMode.HALF_UP);
            }
        }
        if (changeRate != null && latestPrice != null && changeRate.compareTo(BigDecimal.valueOf(-100)) > 0) {
            BigDecimal divisor = BigDecimal.ONE.add(changeRate.divide(BigDecimal.valueOf(100), 8, RoundingMode.HALF_UP));
            if (divisor.compareTo(BigDecimal.ZERO) != 0) {
                return latestPrice.divide(divisor, 6, RoundingMode.HALF_UP);
            }
        }
        return null;
    }

        public InvestmentPriceQuoteEntity resolveImmediateSettlementQuote(
        InvestmentProductEntity product,
        JsonNode baseInfo,
        LocalDate appliedDate,
        LocalDate expectedConfirmDate,
        LocalDateTime syncedAt
    ) {
        upsertFundQuoteFromBaseInfo(product, baseInfo, syncedAt);
        LocalDate effectiveExpectedConfirmDate = expectedConfirmDate == null ? appliedDate : expectedConfirmDate;
        if (!isFundConfirmationReady(effectiveExpectedConfirmDate, syncedAt)) {
            return null;
        }
        return findSettlementQuoteByProductAndDate(product.getId(), appliedDate);
    }

        private void upsertFundQuoteFromBaseInfo(InvestmentProductEntity product, JsonNode baseInfo, LocalDateTime syncedAt) {
        if (product == null || baseInfo == null) {
            return;
        }
        BigDecimal latestPrice = safeDecimal(baseInfo.path("DWJZ").asText(null));
        LocalDate quoteDate = safeDate(baseInfo.path("FSRQ").asText(null));
        if (latestPrice == null || quoteDate == null) {
            return;
        }

        InvestmentPriceQuoteEntity existingQuote = priceQuoteMapper.selectOne(new LambdaQueryWrapper<InvestmentPriceQuoteEntity>()
            .eq(InvestmentPriceQuoteEntity::getProductId, product.getId())
            .eq(InvestmentPriceQuoteEntity::getQuoteDate, quoteDate)
            .last("LIMIT 1"));
        InvestmentPriceQuoteEntity previousQuote = priceQuoteMapper.selectOne(new LambdaQueryWrapper<InvestmentPriceQuoteEntity>()
            .eq(InvestmentPriceQuoteEntity::getProductId, product.getId())
            .lt(InvestmentPriceQuoteEntity::getQuoteDate, quoteDate)
            .orderByDesc(InvestmentPriceQuoteEntity::getQuoteDate)
            .last("LIMIT 1"));

        BigDecimal changeRate = safeDecimal(baseInfo.path("RZDF").asText(null));
        BigDecimal preClosePrice = resolveFundPreClose(existingQuote, previousQuote, latestPrice, changeRate);
        BigDecimal changeAmount = preClosePrice == null
            ? BigDecimal.ZERO.setScale(6, RoundingMode.HALF_UP)
            : latestPrice.subtract(preClosePrice).setScale(6, RoundingMode.HALF_UP);
        BigDecimal normalizedChangeRate = changeRate != null
            ? changeRate.setScale(4, RoundingMode.HALF_UP)
            : rate(changeAmount, preClosePrice);

        saveFundQuote(product.getId(), existingQuote, quoteDate, syncedAt, latestPrice, preClosePrice, changeAmount, normalizedChangeRate);
    }

    /**
     * 基金分类回写：把行情中心的 FTYPE 实际值（东财监管备案分类）落到产品表，
     * 供结算节奏判定使用。分类基本恒定，仅在变化时写库。
     */
    private void syncFundType(InvestmentProductEntity product, JsonNode baseInfo) {
        if (product == null || product.getId() == null) {
            return;
        }
        String fundType = baseInfo.path("FTYPE").asText(null);
        if (fundType == null || fundType.isBlank() || "--".equals(fundType)) {
            return;
        }
        if (Objects.equals(fundType, product.getFundType())) {
            return;
        }
        product.setFundType(fundType);
        InvestmentProductEntity update = new InvestmentProductEntity();
        update.setId(product.getId());
        update.setFundType(fundType);
        productMapper.updateById(update);
        log.info("基金分类同步：symbol={} fundType={}", product.getSymbol(), fundType);
    }

    // ---------- 行情中心网关 ----------

        public JsonNode fetchFundBaseInfo(String code) {
        try {
            return marketQuoteClient.fundBase(code);
        } catch (Exception ex) {
            log.warn("基金基础信息获取失败，code={}", code, ex);
            return objectMapper.createObjectNode();
        }
    }

        public JsonNode fetchFundEstimateInfo(String code) {
        JsonNode cached = fundEstimateCache.get(code, c -> {
            try {
                JsonNode node = marketQuoteClient.fundEstimate(c);
                if (node == null) {
                    // 缓存约定：loader 失败用异常表达，交给失败降级窗口处理
                    throw new IllegalStateException("行情中心返回空估值: " + c);
                }
                return node;
            } catch (Exception ex) {
                log.warn("基金估值获取失败，code={}", code, ex);
                throw ex;
            }
        });
        return cached != null ? cached : objectMapper.createObjectNode();
    }

        public JsonNode fetchTencentQuoteFields(String symbol) {
        // 腾讯快照经 market-service /api/internal/quote/stock/snapshot 获取（ symbol 可能带 sh/sz 前缀，需剥离）
        String bareCode = symbol.replaceFirst("^(?:sh|sz|bj)", "");
        try {
            JsonNode snapshot = marketQuoteClient.stockSnapshot(bareCode);
            if (snapshot == null || !snapshot.path("matched").asBoolean(false)) {
                return objectMapper.createObjectNode();
            }
            ObjectNode node = objectMapper.createObjectNode();
            node.put("name", snapshot.path("name").asText(null));
            node.put("code", snapshot.path("code").asText(null));
            node.put("price", snapshot.path("price").asText(null));
            node.put("prevClose", snapshot.path("prevClose").asText(null));
            node.put("open", snapshot.path("open").asText(null));
            node.put("volume", snapshot.path("volume").asText(null));
            node.put("timeRaw", snapshot.path("timeRaw").asText(null));
            node.put("change", snapshot.path("change").asText(null));
            node.put("changePercent", snapshot.path("changePercent").asText(null));
            node.put("high", snapshot.path("high").asText(null));
            node.put("low", snapshot.path("low").asText(null));
            node.put("turnoverRate", snapshot.path("turnoverRate").asText(null));
            node.put("pe", snapshot.path("pe").asText(null));
            return node;
        } catch (Exception ex) {
            return objectMapper.createObjectNode();
        }
    }
}
