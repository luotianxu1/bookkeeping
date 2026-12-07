package com.example.tool.dto;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

@Data
public class PhotographyOrderResponse {

    private Long id;
    private String orderNo;
    private Long userId;
    private String contactInfo;
    private String orderType;
    private String status;
    private LocalDateTime shootAt;
    private BigDecimal totalAmount;
    private BigDecimal depositAmount;
    private BigDecimal finalAmount;
    private Long depositAccountId;
    private String depositAccountName;
    private Long depositTransactionId;
    private LocalDateTime depositReceivedAt;
    private Long finalAccountId;
    private String finalAccountName;
    private Long finalTransactionId;
    private LocalDateTime finalReceivedAt;
    private String address;
    private String remark;
    private Integer sortOrder;
    /** 关联到本订单的摄影支出明细（勾选摄影支出并选择本订单的流水） */
    private List<PhotographyOrderCostItemResponse> costs;
    /** 关联到本订单的摄影支出合计 */
    private BigDecimal totalCost;
    /** 本单净利润：订金 + 尾款 - 关联成本（按订单金额计算，与收款到账状态无关） */
    private BigDecimal netProfit;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
