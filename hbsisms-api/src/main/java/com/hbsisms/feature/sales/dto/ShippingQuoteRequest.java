package com.hbsisms.feature.sales.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;

/** Cước nhà xe do Sales báo cho khách. */
public record ShippingQuoteRequest(
        @NotNull(message = "Phí giao hàng là bắt buộc")
        @DecimalMin(value = "0.00", message = "Phí giao hàng không được âm")
        BigDecimal fee) {}
