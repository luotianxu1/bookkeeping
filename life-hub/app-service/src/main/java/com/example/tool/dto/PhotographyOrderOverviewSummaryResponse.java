package com.example.tool.dto;

import lombok.Data;

import java.math.BigDecimal;

@Data
public class PhotographyOrderOverviewSummaryResponse {

    private Integer totalOrders;
    private Integer shotOrders;
    private Integer pendingOrders;
    private BigDecimal totalContractAmount;
    private BigDecimal totalReceivedAmount;
    private BigDecimal totalDepositAmount;
    private BigDecimal totalFinalAmount;
    private BigDecimal depositIncome;
    private BigDecimal finalIncome;
    private BigDecimal totalCostAmount;
    /** 未关联具体订单的摄影支出（无法归属到单一订单的成本） */
    private BigDecimal unlinkedCostAmount;
    /** 关联到具体订单的摄影成本合计 */
    private BigDecimal linkedCostAmount;
    private BigDecimal netProfit;
    /** 订单口径净利润：非取消订单订金+尾款 + 已取消订单已收订金 - 关联成本（与到账状态无关），与订单页顶部卡口径一致 */
    private BigDecimal orderNetProfit;
    private BigDecimal pendingFinalAmount;
    private BigDecimal averageContractAmount;
}
