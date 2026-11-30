package com.example.app.service;

import com.example.app.dto.FundProfitPageResponse;
import com.example.app.dto.FundProfitPageSummaryMetricResponse;
import com.example.app.mapper.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;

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
        db.seedCashAccounts();
        db.jdbc.update("INSERT INTO investment_products(id,product_type,symbol,name,market,currency_code,unit_name,price_precision) "
            + "VALUES(1,'fund','017994','测试基金','FUND','CNY','份',4)");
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
}
