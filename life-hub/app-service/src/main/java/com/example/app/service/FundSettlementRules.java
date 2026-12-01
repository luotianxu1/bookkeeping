package com.example.app.service;

import com.example.app.entity.InvestmentProductEntity;

import java.time.LocalDate;

/**
 * 基金净值结算节奏规则。
 *
 * <p>QDII/海外基金跟踪境外市场，受时差与 T+2 结算影响：T 日净值通常 T+2 个交易日才披露，
 * 今日盘中能拿到的最新净值是两个交易日前的。因此"是否已更新"必须按产品结算节奏判定：
 * 境内基金要求净值归属日为今天，跨境基金只要求覆盖到两个交易日前——
 * 最新可得净值抓到即视为已更新，不能拿"归属日 ≠ 今天"去要求跨境基金（永远显示待更新）。</p>
 *
 * <p>判定依据是<b>实际值</b>：行情中心回写的东财 FTYPE（监管备案分类，
 * 如"QDII-普通股票""指数型-海外股票"），存于产品表 fund_type 字段；
 * fund_type 尚未同步到时按产品名称兜底识别。</p>
 */
final class FundSettlementRules {

    private static final String FUND_PRODUCT_TYPE = "fund";

    private FundSettlementRules() {
    }

    /** 是否跨境（QDII/海外）基金：优先 fund_type 实际值，名称匹配兜底。 */
    static boolean isQdiiFund(InvestmentProductEntity product) {
        if (product == null || !FUND_PRODUCT_TYPE.equals(product.getProductType())) {
            return false;
        }
        String fundType = product.getFundType();
        if (fundType != null && !fundType.isBlank()) {
            return fundType.contains("QDII") || fundType.contains("海外");
        }
        return product.getName() != null && product.getName().contains("QDII");
    }

    /**
     * 预期最新净值归属日：境内基金 = 今天；跨境基金 = 两个交易日前（T+2 结算）。
     * 交易日按 A 股日历回退（周末恒休市 + 节假日）；美股本地节假日造成的少量偏差
     * 会被 T+2 的宽裕度吸收，不影响主场景判定。
     */
    static LocalDate expectedLatestNavDate(
        InvestmentProductEntity product,
        MarketCalendarService marketCalendarService,
        LocalDate today
    ) {
        if (!isQdiiFund(product)) {
            return today;
        }
        LocalDate date = today;
        for (int i = 0; i < 2; i++) {
            date = date.minusDays(1);
            while (marketCalendarService.isClosed(date)) {
                date = date.minusDays(1);
            }
        }
        return date;
    }
}
