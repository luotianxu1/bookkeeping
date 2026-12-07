package com.example.tool.dto;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** 摄影订单关联的成本支出明细（来自勾选了摄影支出并关联该订单的流水） */
@Data
public class PhotographyOrderCostItemResponse {

    private Long id;
    private BigDecimal amount;
    private LocalDateTime occurredAt;
    private String remark;
}
