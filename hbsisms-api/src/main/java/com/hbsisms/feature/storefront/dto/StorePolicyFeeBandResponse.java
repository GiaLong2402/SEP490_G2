package com.hbsisms.feature.storefront.dto;

import com.hbsisms.feature.sales.DeliveryFeeHandler;
import com.hbsisms.feature.sales.DeliveryFeeRule;
import java.math.BigDecimal;

/** Bậc phí giao active — chỉ-đọc cho trang chính sách công khai. */
public record StorePolicyFeeBandResponse(
        BigDecimal fromKm,
        BigDecimal toKm,
        BigDecimal fee,
        DeliveryFeeHandler handler,
        boolean customerPaysCarrier,
        String note) {

    public static StorePolicyFeeBandResponse from(DeliveryFeeRule rule) {
        DeliveryFeeHandler handler = rule.getHandler() != null ? rule.getHandler() : DeliveryFeeHandler.SHOP;
        return new StorePolicyFeeBandResponse(
                rule.getFromKm(),
                rule.getToKm(),
                rule.getFee(),
                handler,
                rule.isCustomerPaysCarrier(),
                rule.getNote());
    }
}
