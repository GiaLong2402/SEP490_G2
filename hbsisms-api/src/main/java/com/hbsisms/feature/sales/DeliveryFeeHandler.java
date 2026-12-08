package com.hbsisms.feature.sales;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Arrays;
import java.util.Locale;

/** Ai thực hiện giao theo bậc km (gợi ý vận hành trên quote / admin). */
public enum DeliveryFeeHandler {
    /** Nhân viên cửa hàng giao. */
    SHOP,
    /** Gửi nhà xe — Sale báo cước, khách đồng ý rồi thanh toán trên đơn. */
    BUS;

    @JsonValue
    public String code() {
        return name().toLowerCase(Locale.ROOT);
    }

    @JsonCreator
    public static DeliveryFeeHandler fromCode(String code) {
        if (code == null || code.isBlank()) {
            return SHOP;
        }
        return Arrays.stream(values())
                .filter(h -> h.code().equals(code.trim().toLowerCase(Locale.ROOT)))
                .findFirst()
                .orElse(SHOP);
    }

    public String label() {
        return switch (this) {
            case SHOP -> "Nhân viên";
            case BUS -> "Nhà xe";
        };
    }
}
