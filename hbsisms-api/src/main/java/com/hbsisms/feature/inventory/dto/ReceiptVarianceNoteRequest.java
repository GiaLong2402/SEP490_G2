package com.hbsisms.feature.inventory.dto;

import jakarta.validation.constraints.Size;

/** Lý do (không bắt buộc) khi Chủ cửa hàng không lấy phần giao dư hoặc chấp nhận phần giao thiếu. */
public record ReceiptVarianceNoteRequest(@Size(max = 500, message = "Lý do tối đa 500 ký tự") String note) {
}
