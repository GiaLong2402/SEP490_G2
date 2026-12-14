package com.hbsisms.feature.inventory.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;

/**
 * Body {@code POST /goods-receipts/{id}/complete} — thủ kho xác nhận nhập kho phiếu NVL (Inter 1 dòng 47).
 *
 * @param note bắt buộc khi hàng về trước hôm nay (nhập muộn)
 * @param deliveredOn ngày hàng thực tế về; trống = hôm nay
 */
public record RawReceiptCompleteRequest(
        @NotEmpty(message = "Phiếu phải có ít nhất một dòng") @Valid List<RawReceiptCompleteLineRequest> lines,
        @Size(max = 2000, message = "Ghi chú quá dài") String note,
        LocalDate deliveredOn) {

    public RawReceiptCompleteRequest(List<RawReceiptCompleteLineRequest> lines, String note) {
        this(lines, note, null);
    }
}
