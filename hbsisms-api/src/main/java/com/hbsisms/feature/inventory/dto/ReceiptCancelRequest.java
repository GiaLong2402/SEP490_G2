package com.hbsisms.feature.inventory.dto;

import jakarta.validation.constraints.Size;

/**
 * Body {@code POST /goods-receipts/{id}/cancel} — hủy phiếu còn chờ nhập.
 *
 * @param supplierNoShow phiếu nguyên liệu: {@code true} = hủy vì nhà cung cấp không giao (tính vào lịch sử giao
 *     hàng của nhà cung cấp); {@code false} / trống = cửa hàng tự hủy
 */
public record ReceiptCancelRequest(
        @Size(max = 500, message = "Lý do tối đa 500 ký tự") String reason, Boolean supplierNoShow) {

    public ReceiptCancelRequest(String reason) {
        this(reason, null);
    }
}
