package com.example.app.dto;

import jakarta.validation.constraints.*;
import java.math.BigDecimal;

/**
 * 流水的储蓄目标分配。direction 仅转账需要（deposit=转入计入，withdrawal=转出扣减）；
 * 支出/收入的方向由流水类型决定，后端忽略该字段。查询接口返回时 direction 为记录的存取方向。
 */
public record SavingsAllocation(@NotNull @Positive Long goalId,
    @NotNull @DecimalMin("0.01") @Digits(integer = 16, fraction = 2) BigDecimal amount,
    @Pattern(regexp = "deposit|withdrawal", message = "目标分配方向无效") String direction) {}
