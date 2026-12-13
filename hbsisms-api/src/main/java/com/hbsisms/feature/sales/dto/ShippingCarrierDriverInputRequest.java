package com.hbsisms.feature.sales.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ShippingCarrierDriverInputRequest(
        @NotBlank @Size(max = 120) String name,
        @NotBlank @Size(max = 20) String phone,
        @Size(max = 20) String licensePlate) {}
