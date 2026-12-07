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
    private BigDecimal netProfit;
    private BigDecimal pendingFinalAmount;
    private BigDecimal averageContractAmount;
}
