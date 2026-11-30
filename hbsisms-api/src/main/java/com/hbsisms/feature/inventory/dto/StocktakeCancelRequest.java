package com.hbsisms.feature.inventory.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Body POST /stocktakes/{id}/cancel — bắt buộc lý do hủy. */
public record StocktakeCancelRequest(
        @NotBlank(message = "Lý do hủy là bắt buộc")
        @Size(max = 2000, message = "Lý do tối đa 2000 ký tự")
        String note) {
}
