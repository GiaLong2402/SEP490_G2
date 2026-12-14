package com.hbsisms.feature.inventory.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Một dòng khi xác nhận nhập kho phiếu NVL ({@code POST /goods-receipts/{id}/complete}).
 *
 * @param qtyReceived SL nhà cung cấp giao (có thể khác SL dự kiến; 0 = dòng đó không về). Dư quá mức cho phép thì chỉ
 *     SL dự kiến vào tồn, phần dư chờ Chủ quyết
 * @param lotCode trống → tự sinh
 * @param unitPrice đơn giá nhập / 1 đơn vị — bắt buộc khi SL thực nhận > 0
 * @param lots tách dòng thành nhiều lô khác NSX / HSD, tổng số lượng phải bằng số vào tồn; trống = cả dòng là
 *     một lô theo {@code mfgDate} / {@code expDate}
 */
public record RawReceiptCompleteLineRequest(
        @NotNull(message = "Thiếu dòng phiếu") Long lineId,
        @NotNull(message = "Vui lòng nhập số lượng thực nhận")
                @DecimalMin(value = "0", message = "Số lượng thực nhận không được âm")
                BigDecimal qtyReceived,
        @Size(max = 40, message = "Mã lô tối đa 40 ký tự") String lotCode,
        LocalDate mfgDate,
        LocalDate expDate,
        @DecimalMin(value = "0", message = "Đơn giá không được âm") BigDecimal unitPrice,
        @Valid List<@NotNull(message = "Lô không hợp lệ") RawReceiptLotRequest> lots) {

    /** Dòng không tách lô. */
    public RawReceiptCompleteLineRequest(
            Long lineId,
            BigDecimal qtyReceived,
            String lotCode,
            LocalDate mfgDate,
            LocalDate expDate,
            BigDecimal unitPrice) {
        this(lineId, qtyReceived, lotCode, mfgDate, expDate, unitPrice, null);
    }

    /** Các lô sẽ nhập của dòng: danh sách đã tách, hoặc đúng một lô {@code stockQty} cho cả dòng. */
    public List<RawReceiptLotRequest> lotsFor(BigDecimal stockQty) {
        return lots == null || lots.isEmpty()
                ? List.of(new RawReceiptLotRequest(stockQty, mfgDate, expDate))
                : lots;
    }
}
