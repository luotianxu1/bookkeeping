package com.example.app.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@TableName("transactions")
public class TransactionEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    @TableField("transaction_no")
    private String transactionNo;

    @TableField("user_id")
    private Long userId;

    private String type;
    // 普通流水为正；关联退款/报销到账为负支出，按 occurredAt 冲减支出并增加现金。
    private BigDecimal amount;
    private Long originalTransactionId;
    private String recoveryKind;
    private BigDecimal reimbursementAmount;

    @TableField("currency_code")
    private String currencyCode;

    @TableField(value = "account_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long accountId;

    @TableField(value = "category_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long categoryId;

    @TableField("is_photography_expense")
    private Boolean photographyExpense;

    // 允许清空关联订单：默认 NOT_NULL 策略会把 null 字段从 UPDATE 的 SET 中剔除
    @TableField(value = "photography_order_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long photographyOrderId;

    @TableField(value = "from_account_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long fromAccountId;

    @TableField(value = "to_account_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long toAccountId;

    private String title;

    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String remark;

    @TableField("occurred_at")
    private LocalDateTime occurredAt;

    private String status;

    @TableField("created_at")
    private LocalDateTime createdAt;

    @TableField("updated_at")
    private LocalDateTime updatedAt;
}
