package com.hbsisms.feature.inventory.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Body {@code POST /goods-receipts/{id}/cancel} — hủy phiếu còn chờ nhập.
 *
 * <p>Hủy vì lý do của cửa hàng (đặt nhầm, tạo trùng, không cần nữa...) không tính vào thống kê giao hàng của nhà
 * cung cấp. Hủy vì nhà cung cấp trễ hẹn thì tính một lần giao trễ. Hủy vì hàng không đạt hạn dùng thì tính một phiếu
 * giao thiếu.
 *
 * @param reason lý do hủy, bắt buộc
 * @param supplierLate hủy vì nhà cung cấp trễ hẹn; trống = không
 * @param shelfLifeRejected hủy vì hàng không đạt hạn dùng; trống = không
 */
public record ReceiptCancelRequest(
        @NotBlank(message = "Vui lòng nhập lý do hủy phiếu")
        @Size(max = 500, message = "Lý do tối đa 500 ký tự")
        String reason,
        Boolean supplierLate,
        Boolean shelfLifeRejected) {
}
