package com.hbsisms.feature.inventory;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Arrays;
import java.util.Locale;

/** Vòng đời phiếu kiểm kê (A duyệt / B đếm lại / C hủy). */
public enum StocktakeStatus {
    DRAFT,
    /** Đang đếm / đang kiểm kê lại. */
    COUNTING,
    /** Đã gửi Owner — chờ duyệt chênh lệch. */
    PENDING_APPROVAL,
    /** Owner yêu cầu đếm lại — chờ kho bắt đầu. */
    AWAITING_RECOUNT,
    /** Đã duyệt — tồn đã điều chỉnh (hoặc khớp không lệch). */
    DONE,
    /** Đã hủy — không chỉnh tồn. */
    CANCELLED;

    @JsonValue
    public String code() {
        return name().toLowerCase(Locale.ROOT);
    }

    @JsonCreator
    public static StocktakeStatus fromCode(String code) {
        if (code == null || code.isBlank()) {
            return null;
        }
        return Arrays.stream(values())
                .filter(s -> s.code().equals(code.trim().toLowerCase(Locale.ROOT)))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Trạng thái kiểm kê không hợp lệ: " + code));
    }
}
