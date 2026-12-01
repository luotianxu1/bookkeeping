package com.example.app.service;

import com.example.app.dto.FundProfitPageResponse;
import com.example.app.dto.FundProfitPageSummaryMetricResponse;
import com.example.app.mapper.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/** 基金收益页"今日"收益的可见性一律以净值归属日为准，抓取时刻不得代替净值发布日。 */
class InvestmentFundProfitServiceTest {

    private InvestmentFundProfitService service(AccountingDatabase db) {
        InvestmentPriceHistoryService priceHistory = new InvestmentPriceHistoryService(
            db.mapper(InvestmentTransactionMapper.class), db.mapper(InvestmentPriceQuoteMapper.class));
        return new InvestmentFundProfitService(
            db.mapper(InvestmentPositionMapper.class),
            db.mapper(InvestmentProductMapper.class),
            db.mapper(AccountMapper.class),
            db.mapper(AccountTypeMapper.class),
            new ObjectMapper(),
            mock(MarketCalendarService.class),
            mock(InvestmentQuoteSyncService.class),
            priceHistory);
    }

    private FundProfitPageSummaryMetricResponse todayMetric(FundProfitPageResponse page) {
        return page.getSummary().getShortcuts().stream()
            .filter(item -> "today".equals(item.getKey()))
            .findFirst()
            .orElseThrow();
    }

    private void seed(AccountingDatabase db, LocalDate quoteDate) {
        seedProduct(db, "测试基金", null);
        seedPositionAndQuotes(db, quoteDate);
    }

    /** fundType 为东财 FTYPE 实际值（如"指数型-海外股票"），null 表示尚未同步到 */
    private void seedProduct(AccountingDatabase db, String productName, String fundType) {
        if (fundType == null) {
            db.jdbc.update("INSERT INTO investment_products(id,product_type,symbol,name,market,currency_code,unit_name,price_precision) "
                + "VALUES(1,'fund','017994',?,'FUND','CNY','份',4)", productName);
        } else {
            db.jdbc.update("INSERT INTO investment_products(id,product_type,symbol,name,market,currency_code,unit_name,price_precision,fund_type) "
                + "VALUES(1,'fund','017994',?,'FUND','CNY','份',4,?)", productName, fundType);
        }
    }

    private void seedPositionAndQuotes(AccountingDatabase db, LocalDate quoteDate) {
        db.seedCashAccounts();
        db.jdbc.update("INSERT INTO investment_positions(id,user_id,account_id,product_id,holding_quantity,available_quantity,"
            + "frozen_quantity,cost_amount,avg_cost_price,current_price,market_value,cumulative_profit,day_profit,day_profit_rate,"
            + "status,subscription_status,dividend_type,created_at,last_synced_at) "
            + "VALUES(1,1,3,1,100,100,0,100,1,1.2,120,20,20,20,'active','confirmed','cash',CURRENT_TIMESTAMP,?)",
            quoteDate.atTime(23, 35));
        // 前一日净值与最新净值，确保价格历史可算出可预期的区间收益
        db.jdbc.update("INSERT INTO investment_price_quotes(product_id,quote_date,quote_time,close_price,source) "
            + "VALUES(1,?,?,1.1,'TEST')", quoteDate.minusDays(1), quoteDate.minusDays(1).atTime(23, 35));
        db.jdbc.update("INSERT INTO investment_price_quotes(product_id,quote_date,quote_time,close_price,source) "
            + "VALUES(1,?,?,1.2,'TEST')", quoteDate, quoteDate.atTime(23, 35));
    }

    @Test
    void todayProfitHiddenWhenLatestNavBelongsToPreviousDay() throws Exception {
        try (var db = new AccountingDatabase()) {
            LocalDate yesterday = LocalDate.now().minusDays(1);
            seed(db, yesterday);
            var metric = todayMetric(service(db).fundProfitPage(1L, null, "day", null, null));
            assertNull(metric.getProfit(), "净值归属日非今天时今日收益必须不可见");
            assertNull(metric.getProfitRate());
        }
    }

    @Test
    void todayProfitVisibleWhenLatestNavBelongsToToday() throws Exception {
        try (var db = new AccountingDatabase()) {
            seed(db, LocalDate.now());
            var metric = todayMetric(service(db).fundProfitPage(1L, null, "day", null, null));
            assertNotNull(metric.getProfit(), "净值归属日为今天时今日收益应可见");
            assertEquals(0, new BigDecimal("20").compareTo(metric.getProfit()), "命中 stored-today-profit，取持仓 day_profit");
        }
    }

    /**
     * 跨境基金按 T+2 结算：fund_type 实际值（东财 FTYPE"指数型-海外股票"）判定，
     * 名称不含 QDII 也必须识别——最新净值日为昨天（两个交易日前之内）即视为已更新。
     */
    @Test
    void crossBorderTodayProfitVisibleWhenLatestNavIsPreviousDay() throws Exception {
        try (var db = new AccountingDatabase()) {
            seedProduct(db, "摩根标普500指数人民币A", "指数型-海外股票");
            seedPositionAndQuotes(db, LocalDate.now().minusDays(1));
            var metric = todayMetric(service(db).fundProfitPage(1L, null, "day", null, null));
            assertNotNull(metric.getProfit(), "跨境基金最新净值为昨日（T+2 内）时今日收益应可见");
            assertEquals(0, new BigDecimal("20").compareTo(metric.getProfit()));
        }
    }

    /** 跨境基金最新净值日早于 T+2 预期日（两个交易日前）时仍未跟上结算节奏，今日收益不可见。 */
    @Test
    void crossBorderTodayProfitHiddenWhenLatestNavOlderThanSettlementExpectation() throws Exception {
        try (var db = new AccountingDatabase()) {
            seedProduct(db, "摩根标普500指数人民币A", "指数型-海外股票");
            seedPositionAndQuotes(db, LocalDate.now().minusDays(3));
            var metric = todayMetric(service(db).fundProfitPage(1L, null, "day", null, null));
            assertNull(metric.getProfit(), "跨境基金净值落后于 T+2 预期日时今日收益必须不可见");
        }
    }

    /** fund_type 尚未同步到时按名称兜底识别 QDII（存量数据平滑过渡）。 */
    @Test
    void nameFallbackIdentifiesQdiiWhenFundTypeMissing() throws Exception {
        try (var db = new AccountingDatabase()) {
            seedProduct(db, "摩根标普500指数(QDII)人民币A", null);
            seedPositionAndQuotes(db, LocalDate.now().minusDays(1));
            var metric = todayMetric(service(db).fundProfitPage(1L, null, "day", null, null));
            assertNotNull(metric.getProfit(), "fund_type 缺失时名称含 QDII 仍按 T+2 判定");
        }
    }

    /** fund_type 实际值优先于名称：名称含 QDII 但备案分类为境内类型时按 T+1（昨日净值不算已更新）。 */
    @Test
    void fundTypeActualValueOverridesQdiiInName() throws Exception {
        try (var db = new AccountingDatabase()) {
            seedProduct(db, "某混合(QDII)人民币A", "混合型-偏股");
            seedPositionAndQuotes(db, LocalDate.now().minusDays(1));
            var metric = todayMetric(service(db).fundProfitPage(1L, null, "day", null, null));
            assertNull(metric.getProfit(), "fund_type 为境内分类时必须按 T+1 判定，昨日净值不可见");
        }
    }

    /**
     * 今天的净值尚未发布时，QDII 也不能拿上一净值日收益冒充今天，直接按 0 展示；
     * 历史日期仍保留"最近已结算净值日"口径（见下面的 pastDate... 测试）。
     */
    @Test
    void todayViewShowsZeroForCrossBorderFundWhenNavNotPublished() throws Exception {
        try (var db = new AccountingDatabase()) {
            db.seedCashAccounts();
            // 境内基金：净值已到今天（决定日视图锚定日 = 今天）
            db.jdbc.update("INSERT INTO investment_products(id,product_type,symbol,name,market,currency_code,unit_name,price_precision,fund_type) "
                + "VALUES(1,'fund','017994','境内混合基金','FUND','CNY','份',4,'混合型-偏股')");
            seedPositionWithDayProfit(db, 1, 1, "20");
            db.jdbc.update("INSERT INTO investment_price_quotes(product_id,quote_date,quote_time,close_price,source) "
                + "VALUES(1,?,?,1.1,'TEST')", LocalDate.now().minusDays(1), LocalDate.now().minusDays(1).atTime(23, 35));
            db.jdbc.update("INSERT INTO investment_price_quotes(product_id,quote_date,quote_time,close_price,source) "
                + "VALUES(1,?,?,1.2,'TEST')", LocalDate.now(), LocalDate.now().atTime(23, 35));
            // QDII（T+2）：最新净值停在昨天，今天的净值尚未发布
            db.jdbc.update("INSERT INTO investment_products(id,product_type,symbol,name,market,currency_code,unit_name,price_precision,fund_type) "
                + "VALUES(2,'fund','270042','广发纳指ETF联接人民币A','FUND','CNY','份',4,'指数型-海外股票')");
            seedPositionWithDayProfit(db, 2, 2, "15");
            db.jdbc.update("INSERT INTO investment_price_quotes(product_id,quote_date,quote_time,close_price,source) "
                + "VALUES(2,?,?,1.1,'TEST')", LocalDate.now().minusDays(2), LocalDate.now().minusDays(2).atTime(23, 35));
            db.jdbc.update("INSERT INTO investment_price_quotes(product_id,quote_date,quote_time,close_price,source) "
                + "VALUES(2,?,?,1.2,'TEST')", LocalDate.now().minusDays(1), LocalDate.now().minusDays(1).atTime(23, 35));

            var page = service(db).fundProfitPage(1L, null, "day", null, null);
            var qdii = page.getDetails().stream()
                .filter(item -> "270042".equals(item.getProductSymbol()))
                .findFirst()
                .orElseThrow();
            assertNotNull(qdii.getPeriodProfit(), "今日净值未发布时明细仍要有收益字段");
            assertEquals(0, new BigDecimal("0").compareTo(qdii.getPeriodProfit()),
                "今日净值未发布时 QDII 应按 0 展示，实际=" + qdii.getPeriodProfit());
        }
    }

    /**
     * 今天（12/1）净值尚未发布、最新净值停在昨天时，页面仍应定位到今天，
     * 选中日期/日历/锚点都用今天，今天的收益按 0 展示，且"今日"快捷项继续不可见。
     */
    @Test
    void dayViewAnchorsToTodayWhenLatestNavIsPreviousDay() throws Exception {
        try (var db = new AccountingDatabase()) {
            LocalDate yesterday = LocalDate.now().minusDays(1);
            seed(db, yesterday);
            db.jdbc.update("UPDATE investment_positions SET created_at = ? WHERE id = 1", yesterday.minusDays(2).atStartOfDay());
            var page = service(db).fundProfitPage(1L, null, "day", YearMonth.from(LocalDate.now()).toString(), null);

            assertEquals(LocalDate.now().toString(), page.getSelectedKey(), "日视图默认选中今天");
            assertEquals(YearMonth.from(LocalDate.now()).toString(), page.getAnchor(), "锚点月份应为当前月");
            assertEquals(LocalDate.now(), page.getSelection().getStartDate(), "区间应定位到今天");
            assertEquals(0, new BigDecimal("0").compareTo(page.getSelection().getProfit()),
                "今日净值未发布时选中收益应为 0，实际=" + page.getSelection().getProfit());
            assertNull(todayMetric(page).getProfit(), "今日净值未发布时今日快捷项仍不可见");

            var monthMetric = page.getSummary().getShortcuts().stream()
                .filter(item -> "month".equals(item.getKey()))
                .findFirst()
                .orElseThrow();
            assertEquals(0, new BigDecimal("0").compareTo(monthMetric.getProfit()),
                "月初今日净值未发布时本月收益应为 0，实际=" + monthMetric.getProfit());

            var todayCell = page.getCalendarItems().stream()
                .filter(item -> LocalDate.now().equals(item.getStartDate()))
                .findFirst()
                .orElseThrow();
            assertTrue(todayCell.getCurrent(), "日历当前标记应为今天");
            assertEquals(0, new BigDecimal("0").compareTo(todayCell.getProfit()),
                "今天净值未发布时日历收益应为 0，实际=" + todayCell.getProfit());

            var todayTrend = page.getTrendPoints().stream()
                .filter(item -> LocalDate.now().equals(item.getDate()))
                .findFirst()
                .orElseThrow();
            assertEquals(0, new BigDecimal("0").compareTo(todayTrend.getProfit()),
                "今天净值未发布时趋势点应为 0，实际=" + todayTrend.getProfit());
        }
    }

    /** 历史日期仍按各基金实际结算节奏取最近已结算净值收益，今天的 0 规则不影响历史回看。 */
    @Test
    void pastDateViewShowsLatestSettledGainForCrossBorderFundWhenNavNotPublished() throws Exception {
        try (var db = new AccountingDatabase()) {
            LocalDate pastDate = LocalDate.now().minusDays(1);
            db.seedCashAccounts();
            db.jdbc.update("INSERT INTO investment_products(id,product_type,symbol,name,market,currency_code,unit_name,price_precision,fund_type) "
                + "VALUES(1,'fund','270042','广发纳指ETF联接人民币A','FUND','CNY','份',4,'指数型-海外股票')");
            seedPositionWithDayProfit(db, 1, 1, "15");
            db.jdbc.update("UPDATE investment_positions SET created_at = ? WHERE id = 1", pastDate.minusDays(5).atStartOfDay());
            LocalDate settledDate = pastDate.minusDays(1);
            db.jdbc.update("INSERT INTO investment_price_quotes(product_id,quote_date,quote_time,close_price,source) "
                + "VALUES(1,?,?,1.1,'TEST')", settledDate.minusDays(1), settledDate.minusDays(1).atTime(23, 35));
            db.jdbc.update("INSERT INTO investment_price_quotes(product_id,quote_date,quote_time,close_price,source) "
                + "VALUES(1,?,?,1.2,'TEST')", settledDate, settledDate.atTime(23, 35));

            var page = service(db).fundProfitPage(
                1L, null, "day", YearMonth.from(pastDate).toString(), pastDate.toString());
            var qdii = page.getDetails().stream()
                .filter(item -> "270042".equals(item.getProductSymbol()))
                .findFirst()
                .orElseThrow();
            assertEquals(0, new BigDecimal("15").compareTo(qdii.getPeriodProfit()),
                "历史日期 QDII 应显示最近已结算净值日收益，实际=" + qdii.getPeriodProfit());
        }
    }

    private void seedPositionWithDayProfit(AccountingDatabase db, int positionId, int productId, String dayProfit) {
        db.jdbc.update("INSERT INTO investment_positions(id,user_id,account_id,product_id,holding_quantity,available_quantity,"
            + "frozen_quantity,cost_amount,avg_cost_price,current_price,market_value,cumulative_profit,day_profit,day_profit_rate,"
            + "status,subscription_status,dividend_type,created_at,last_synced_at) "
            + "VALUES(" + positionId + ",1,3," + productId + ",100,100,0,100,1,1.2,120,20," + dayProfit + ",20,"
            + "'active','confirmed','cash',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)");
    }
}
