package com.hbsisms.feature.sales.dto;

import com.hbsisms.feature.sales.DeliveryFeeRule;
import java.math.BigDecimal;

public record DeliveryFeeRuleResponse(
        Long id,
        BigDecimal fromKm,
        BigDecimal toKm,
        BigDecimal fee,
        BigDecimal perKmOver,
        boolean active,
        int sortOrder) {

    public static DeliveryFeeRuleResponse from(DeliveryFeeRule rule) {
        return new DeliveryFeeRuleResponse(
                rule.getId(),
                rule.getFromKm(),
                rule.getToKm(),
                rule.getFee(),
                rule.getPerKmOver(),
                rule.isActive(),
                rule.getSortOrder());
    }
}
