package com.hbsisms.feature.storefront.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Body POST /me/orders/{code}/cancel — khách hủy đơn. */
public record MeOrderCancelRequest(
        @NotBlank(message = "Vui lòng chọn hoặc nhập lý do hủy")
        @Size(max = 500, message = "Lý do hủy tối đa 500 ký tự")
        String reason) {}
