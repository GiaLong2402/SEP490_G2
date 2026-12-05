package com.hbsisms.feature.sales;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Arrays;
import java.util.Locale;

/** Ai chịu phí giao trên đơn (snapshot lúc đặt). */
public enum ShippingFeePayer {
    CUSTOMER,
    SHOP;

    @JsonValue
    public String code() {
        return name().toLowerCase(Locale.ROOT);
    }

    @JsonCreator
    public static ShippingFeePayer fromCode(String code) {
        if (code == null || code.isBlank()) {
            return CUSTOMER;
        }
        return Arrays.stream(values())
                .filter(p -> p.code().equals(code.trim().toLowerCase(Locale.ROOT)))
                .findFirst()
                .orElse(CUSTOMER);
    }
}
