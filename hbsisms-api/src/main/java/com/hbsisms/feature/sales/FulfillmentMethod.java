package com.hbsisms.feature.sales;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Arrays;
import java.util.Locale;

/**
 * How goods reach the customer.
 * {@link #PARTNER_DELIVERY} giữ để đọc DB cũ; API input {@code partner_delivery} map về {@link #SHOP_DELIVERY}
 * ("Giao tận nơi"). Runner migrate dữ liệu cũ.
 */
public enum FulfillmentMethod {
    SHOP_DELIVERY,
    PICKUP,
    /** @deprecated Gộp vào {@link #SHOP_DELIVERY}; chỉ còn để Hibernate đọc hàng chưa migrate. */
    @Deprecated
    PARTNER_DELIVERY;

    @JsonValue
    public String code() {
        return name().toLowerCase(Locale.ROOT);
    }

    @JsonCreator
    public static FulfillmentMethod fromCode(String code) {
        if (code == null || code.isBlank()) {
            throw new IllegalArgumentException("Cách nhận hàng không hợp lệ");
        }
        String normalized = code.trim().toLowerCase(Locale.ROOT);
        if ("partner_delivery".equals(normalized)) {
            return SHOP_DELIVERY;
        }
        return Arrays.stream(values())
                .filter(method -> method.code().equals(normalized))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Cách nhận hàng không hợp lệ: " + code));
    }

    /** Chuẩn hóa giá trị cũ: partner → shop. */
    public FulfillmentMethod normalized() {
        return this == PARTNER_DELIVERY ? SHOP_DELIVERY : this;
    }
}
