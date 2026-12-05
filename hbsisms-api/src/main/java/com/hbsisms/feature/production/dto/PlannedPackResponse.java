package com.hbsisms.feature.production.dto;

import com.hbsisms.feature.catalog.PackSizes;
import com.hbsisms.feature.production.ProductionOrderPlannedPack;
import java.math.BigDecimal;

public record PlannedPackResponse(
        Long variantId,
        String sku,
        String packLabel,
        BigDecimal trayKg,
        BigDecimal qty) {

    public static PlannedPackResponse from(ProductionOrderPlannedPack pack) {
        var variant = pack.getVariant();
        return new PlannedPackResponse(
                variant.getId(),
                variant.getSku(),
                variant.getPackLabel(),
                PackSizes.weightKg(variant),
                pack.getQty());
    }
}
