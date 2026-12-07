package com.hbsisms.feature.inventory.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;

/** Body {@code PATCH /goods-receipts/{id}/expected-date} — nhà cung cấp hẹn lại ngày giao. */
public record ReceiptRescheduleRequest(
        @NotNull(message = "Vui lòng chọn ngày hẹn mới") LocalDate expectedDate,
        @NotBlank(message = "Vui lòng nhập lý do dời hẹn") @Size(max = 500, message = "Lý do tối đa 500 ký tự")
                String reason) {
}
