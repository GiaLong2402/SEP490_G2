package com.hbsisms.feature.sales;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Arrays;
import java.util.Locale;

/**
 * Lý do giao thất bại — quyết định ai chịu phí lần đầu / phí giao lại (phan-tich-dau-viec mục 05).
 */
public enum DeliveryFailureReason {
    /** Giao trễ, sai hàng, hàng hỏng — lỗi cửa hàng → giao lại miễn phí. */
    SHOP_FAULT,
    /** Khách không nghe máy / không có nhà — thu thêm phí giao lại. */
    CUSTOMER_UNAVAILABLE,
    /** Sai địa chỉ do khách — thu phí theo địa chỉ mới. */
    WRONG_ADDRESS,
    /** Khách từ chối nhận — nhập lại kho / trả hàng. */
    CUSTOMER_REFUSED,
    /** Lý do khác — ghi chú bắt buộc; miễn phí giao lại phải có lý do trong note. */
    OTHER;

    @JsonValue
    public String code() {
        return name().toLowerCase(Locale.ROOT);
    }

    @JsonCreator
    public static DeliveryFailureReason fromCode(String code) {
        if (code == null || code.isBlank()) {
            throw new IllegalArgumentException("Lý do thất bại không hợp lệ");
        }
        return Arrays.stream(values())
                .filter(r -> r.code().equals(code.trim().toLowerCase(Locale.ROOT)))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Lý do thất bại không hợp lệ: " + code));
    }

    public String label() {
        return switch (this) {
            case SHOP_FAULT -> "Giao trễ / sai hàng / hàng hỏng";
            case CUSTOMER_UNAVAILABLE -> "Khách không nghe máy / không có nhà";
            case WRONG_ADDRESS -> "Sai địa chỉ do khách";
            case CUSTOMER_REFUSED -> "Khách từ chối nhận";
            case OTHER -> "Lý do khác";
        };
    }

    /** Lỗi cửa hàng → giao lại miễn phí. */
    public boolean shopFault() {
        return this == SHOP_FAULT;
    }

    /** Lỗi khách → thu thêm phí giao lại (trừ từ chối nhận — xử lý trả hàng). */
    public boolean chargeRedelivery() {
        return this == CUSTOMER_UNAVAILABLE || this == WRONG_ADDRESS;
    }
}
