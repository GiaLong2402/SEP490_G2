package com.hbsisms.feature.inventory;

import com.fasterxml.jackson.annotation.JsonValue;
import com.hbsisms.common.exception.ApiException;
import java.util.Arrays;
import java.util.Locale;

/**
 * Tình trạng giao hàng của nhà cung cấp trên phiếu nhập nguyên liệu (tính theo ngày, so với ngày hẹn ban đầu).
 *
 * <p>{@code EARLY} / {@code ON_TIME} / {@code LATE} được lưu lại lúc nhập kho (nhà cung cấp luôn giao, hủy phiếu là
 * quyết định của cửa hàng nên không có kết quả giao hàng).
 * {@code WAITING} / {@code OVERDUE} không lưu — tính theo ngày hôm nay khi phiếu còn chờ nhập.
 */
public enum DeliveryStatus {
    /** Còn chờ: chưa tới ngày hẹn, hoặc trễ trong số ngày cho phép (chỉnh ở màn Cấu hình). */
    WAITING,
    /** Còn chờ, đã trễ quá số ngày cho phép: cần hủy phiếu và đặt nơi khác. */
    OVERDUE,
    EARLY,
    ON_TIME,
    LATE,
    /**
     * Dữ liệu cũ: phiếu hủy vì "nhà cung cấp không giao" (đã bỏ). Chỉ còn để đọc được các dòng cũ trong DB; không ghi
     * mới, không lọc, không tính thống kê. Xóa khi đã dọn DB.
     */
    @Deprecated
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
                .filter(status -> status != NOT_DELIVERED && status.code().equals(normalized))
                .findFirst()
                .orElseThrow(() -> ApiException.badRequest("Tình trạng giao hàng không hợp lệ"));
    }

    /** Kết quả khi hàng về ngày {@code deliveredOn}, hẹn ngày {@code due}. */
    public static DeliveryStatus judge(java.time.LocalDate deliveredOn, java.time.LocalDate due) {
        int cmp = deliveredOn.compareTo(due);
        return cmp < 0 ? EARLY : cmp == 0 ? ON_TIME : LATE;
    }
}
