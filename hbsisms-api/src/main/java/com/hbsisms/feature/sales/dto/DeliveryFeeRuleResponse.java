package com.hbsisms.feature.sales.dto;

import com.hbsisms.feature.sales.DeliveryFeeHandler;
import com.hbsisms.feature.sales.DeliveryFeeRule;
import java.math.BigDecimal;

public record DeliveryFeeRuleResponse(
        Long id,
        BigDecimal fromKm,
        BigDecimal toKm,
        BigDecimal fee,
        BigDecimal perKmOver,
        DeliveryFeeHandler handler,
        boolean customerPaysCarrier,
        String note,
        boolean active,
        int sortOrder) {

    public static DeliveryFeeRuleResponse from(DeliveryFeeRule rule) {
        DeliveryFeeHandler handler = rule.getHandler() != null ? rule.getHandler() : DeliveryFeeHandler.SHOP;
        return new DeliveryFeeRuleResponse(
                rule.getId(),
                rule.getFromKm(),
                rule.getToKm(),
                rule.getFee(),
                rule.getPerKmOver(),
                handler,
                rule.isCustomerPaysCarrier(),
                rule.getNote(),
                rule.isActive(),
                rule.getSortOrder());
    }
}
