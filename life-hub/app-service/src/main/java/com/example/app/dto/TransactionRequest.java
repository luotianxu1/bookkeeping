package com.example.app.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
public class TransactionRequest {
    /** null 在修改时保留既有分配；空列表表示取消关联。 */
    @jakarta.validation.Valid
    @Size(max = 100, message = "单笔最多关联100个储蓄目标")
    private java.util.List<SavingsAllocation> savingsAllocations;

    @jakarta.validation.constraints.Pattern(regexp = "[A-Za-z0-9_-]{16,64}", message = "请求 ID 格式无效")
    private String requestId;

    @NotNull(message = "用户ID不能为空")
    private Long userId;

    @NotBlank(message = "流水类型不能为空")
    private String type;

    @NotNull(message = "金额不能为空")
    @DecimalMin(value = "0.01", message = "金额必须大于0")
    private BigDecimal amount;

    @Size(min = 3, max = 3, message = "币种编码必须为3个字符")
    private String currencyCode;

    // 收支流水必填；转账流水为空，改用 fromAccountId/toAccountId
    private Long accountId;

    // 收支流水必填；转账流水为空
    private Long categoryId;

    /** 支出流水可勾选：计入摄影订单总览成本；非支出流水强制为 false。 */
    private Boolean photographyExpense;

    /** 勾选摄影支出时可选择归属的摄影订单（可选）；非支出流水强制为空。 */
    private Long photographyOrderId;

    // 转出账户ID；转账流水必填
    private Long fromAccountId;

    // 转入账户ID；转账流水必填
    private Long toAccountId;

    @Size(max = 120, message = "标题不能超过120个字符")
    private String title;

    @Size(max = 500, message = "备注不能超过500个字符")
    private String remark;

    @NotNull(message = "发生时间不能为空")
    private LocalDateTime occurredAt;
}
