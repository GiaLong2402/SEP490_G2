package com.hbsisms.feature.inventory;

import com.fasterxml.jackson.annotation.JsonValue;
import com.hbsisms.common.exception.ApiException;
import java.util.Arrays;
import java.util.Locale;

/**
 * Tình trạng giao hàng của nhà cung cấp trên phiếu nhập nguyên liệu (tính theo ngày, so với ngày hẹn ban đầu).
 *
 * <p>{@code EARLY} / {@code ON_TIME} / {@code LATE} / {@code NOT_DELIVERED} được lưu lại lúc nhập kho / hủy phiếu.
 * {@code WAITING} / {@code OVERDUE} không lưu — tính theo ngày hôm nay khi phiếu còn chờ nhập.
 */
public enum DeliveryStatus {
    /** Còn chờ, chưa tới (hoặc đúng) ngày hẹn. */
    WAITING,
    /** Còn chờ, đã qua ngày hẹn mà hàng chưa về. */
    OVERDUE,
    EARLY,
    ON_TIME,
    LATE,
    /** Hủy phiếu vì nhà cung cấp không giao. */
    NOT_DELIVERED;

    @JsonValue
    public String code() {
        return name().toLowerCase(Locale.ROOT);
    }

    /** Ô lọc "Giao hàng": thêm {@code short} = giao thiếu (không phải một giá trị của enum). */
    public static DeliveryStatus fromCode(String code) {
        if (code == null || code.isBlank()) {
            return null;
        }
        String normalized = code.trim().toLowerCase(Locale.ROOT);
        return Arrays.stream(values())
                .filter(status -> status.code().equals(normalized))
                .findFirst()
                .orElseThrow(() -> ApiException.badRequest("Tình trạng giao hàng không hợp lệ"));
    }

    /** Kết quả khi hàng về ngày {@code deliveredOn}, hẹn ngày {@code due}. */
    public static DeliveryStatus judge(java.time.LocalDate deliveredOn, java.time.LocalDate due) {
        int cmp = deliveredOn.compareTo(due);
        return cmp < 0 ? EARLY : cmp == 0 ? ON_TIME : LATE;
    }
}
