package com.hbsisms.feature.catalog.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;

/** One volume-tier row inside {@link VariantRequest} — matches FE tier object. */
public record TierInput(
        @NotNull(message = "Số khay tối thiểu là bắt buộc") Integer minQtyKhay,
        @NotNull(message = "% giảm bậc là bắt buộc")
                @DecimalMin(value = "0.01", message = "% giảm phải lớn hơn 0")
                @DecimalMax(value = "5", message = "% giảm tối đa 5")
                BigDecimal discountPercent) {}
