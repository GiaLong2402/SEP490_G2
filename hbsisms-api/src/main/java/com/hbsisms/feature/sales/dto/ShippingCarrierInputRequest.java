package com.hbsisms.feature.sales.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ShippingCarrierInputRequest(
        @NotBlank @Size(max = 160) String name,
        @Size(max = 80) String route,
        @Size(max = 20) String phone,
        @Size(max = 500) String note,
        Boolean active,
        Integer sortOrder) {}
