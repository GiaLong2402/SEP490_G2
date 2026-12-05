package com.hbsisms.feature.sales;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Arrays;
import java.util.Locale;

/** Ai đi giao chuyến (nội bộ). */
public enum ShipperType {
    STAFF,
    CARRIER;

    @JsonValue
    public String code() {
        return name().toLowerCase(Locale.ROOT);
    }

    @JsonCreator
    public static ShipperType fromCode(String code) {
        if (code == null || code.isBlank()) {
            throw new IllegalArgumentException("Loại người giao không hợp lệ");
        }
        return Arrays.stream(values())
                .filter(t -> t.code().equals(code.trim().toLowerCase(Locale.ROOT)))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Loại người giao không hợp lệ: " + code));
    }

    public String label() {
        return switch (this) {
            case STAFF -> "Nhân viên";
            case CARRIER -> "Đơn vị vận chuyển";
        };
    }
}
