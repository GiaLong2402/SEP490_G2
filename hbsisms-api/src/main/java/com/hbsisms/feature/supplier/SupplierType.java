package com.hbsisms.feature.supplier;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import com.hbsisms.common.exception.ApiException;
import java.util.Arrays;
import java.util.Locale;

/** Loại nhà cung cấp nguyên liệu. JSON dạng chữ thường: vessel | market | company | other. */
public enum SupplierType {
    /** Tàu / đội tàu đánh bắt. */
    VESSEL,
    /** Chợ đầu mối / người bán ở chợ. */
    MARKET,
    /** Đại lý, công ty, cơ sở bán bao bì / gia vị. */
    COMPANY,
    OTHER;

    @JsonValue
    public String code() {
        return name().toLowerCase(Locale.ROOT);
    }

    /** Bỏ trống → null. */
    @JsonCreator
    public static SupplierType fromCode(String code) {
        if (code == null || code.isBlank()) {
            return null;
        }
        return Arrays.stream(values())
                .filter(t -> t.code().equals(code.trim().toLowerCase(Locale.ROOT)))
                .findFirst()
                .orElseThrow(() -> ApiException.badRequest("Loại nhà cung cấp không hợp lệ"));
    }
}
