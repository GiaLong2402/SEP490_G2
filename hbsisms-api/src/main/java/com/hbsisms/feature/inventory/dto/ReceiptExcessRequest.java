package com.hbsisms.feature.inventory.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Body {@code POST /goods-receipts/{id}/excess}: Chủ cửa hàng nhập thêm phần giao dư đang chờ. Mỗi dòng thành một
 * lô mới; món không gửi hoặc số lượng chưa hết thì phần còn lại coi như không lấy.
 */
public record ReceiptExcessRequest(
        @NotEmpty(message = "Vui lòng nhập số lượng nhận thêm") @Valid List<Line> lines,
        @Size(max = 500, message = "Ghi chú tối đa 500 ký tự") String note) {

    public record Line(
            @NotNull(message = "Thiếu dòng phiếu") Long lineId,
            @NotNull(message = "Vui lòng nhập số lượng nhận thêm")
                    @DecimalMin(value = "0.001", message = "Số lượng nhận thêm phải lớn hơn 0")
                    BigDecimal qty,
            /** Trống = theo đơn giá dòng phiếu. */
            @DecimalMin(value = "0.01", message = "Đơn giá phải lớn hơn 0") BigDecimal unitPrice,
            LocalDate mfgDate,
            LocalDate expDate) {
    }
}
