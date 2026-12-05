package com.hbsisms.feature.inventory.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.time.LocalDate;

public record PurchasePriceApplyRequest(
        @NotNull @DecimalMin(value = "0.01", inclusive = true, message = "Đơn giá phải > 0")
                BigDecimal unitPrice,
        @NotNull LocalDate effectiveFrom,
        String note) {}
