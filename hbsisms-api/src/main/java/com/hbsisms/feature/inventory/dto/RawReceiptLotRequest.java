package com.hbsisms.feature.inventory.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Một lô khi tách dòng phiếu NVL (hàng về gồm nhiều bao khác NSX / HSD). Mã lô luôn tự sinh, đơn giá theo dòng.
 */
public record RawReceiptLotRequest(
        @NotNull(message = "Vui lòng nhập số lượng của từng lô")
                @DecimalMin(value = "0", inclusive = false, message = "Số lượng từng lô phải lớn hơn 0")
                @Digits(integer = 9, fraction = 3, message = "Số lượng từng lô tối đa 3 số lẻ")
                BigDecimal qty,
        LocalDate mfgDate,
        LocalDate expDate) {
}
