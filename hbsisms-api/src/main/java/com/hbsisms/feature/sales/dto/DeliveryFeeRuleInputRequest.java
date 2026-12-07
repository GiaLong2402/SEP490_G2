package com.hbsisms.feature.sales.dto;

import com.hbsisms.feature.sales.DeliveryFeeHandler;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;

public record DeliveryFeeRuleInputRequest(
        @NotNull @DecimalMin("0") BigDecimal fromKm,
        BigDecimal toKm,
        @NotNull @DecimalMin("0") BigDecimal fee,
        @NotNull @DecimalMin("0") BigDecimal perKmOver,
        DeliveryFeeHandler handler,
        Boolean customerPaysCarrier,
        String note,
        Boolean active,
        Integer sortOrder) {}
