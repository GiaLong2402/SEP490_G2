package com.hbsisms.feature.sales.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;

public record ShippingCarrierStopInputRequest(
        @NotBlank @Size(max = 160) String name,
        @NotBlank @Size(max = 500) String addressText,
        @NotNull BigDecimal latitude,
        @NotNull BigDecimal longitude,
        Boolean active,
        Integer sortOrder) {}
