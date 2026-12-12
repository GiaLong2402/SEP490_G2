package com.hbsisms.feature.inventory.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Body {@code POST /goods-receipts/{id}/cancel} — hủy phiếu còn chờ nhập.
 *
 * <p>Hủy luôn là quyết định của cửa hàng (đặt nhầm, tạo trùng, không cần nữa...): theo quy định nhà cung cấp luôn
 * giao hàng (sớm / đúng hẹn / trễ), nên hủy phiếu không tính vào thống kê giao hàng của nhà cung cấp.
 *
 * @param reason lý do hủy, bắt buộc
 */
public record ReceiptCancelRequest(
        @NotBlank(message = "Vui lòng nhập lý do hủy phiếu")
        @Size(max = 500, message = "Lý do tối đa 500 ký tự")
        String reason) {
}
