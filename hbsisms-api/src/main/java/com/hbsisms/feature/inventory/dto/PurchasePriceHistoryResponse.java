package com.hbsisms.feature.inventory.dto;

import com.hbsisms.feature.inventory.PurchasePriceHistory;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

public record PurchasePriceHistoryResponse(
        Long id,
        Long rawMaterialId,
        String rawMaterialCode,
        String rawMaterialName,
        BigDecimal unitPrice,
        LocalDate effectiveFrom,
        LocalDate effectiveTo,
        boolean current,
        String note,
        Long createdByUserId,
        String createdByName,
        Instant createdAt) {

    public static PurchasePriceHistoryResponse from(PurchasePriceHistory row, String createdByName) {
        var raw = row.getRawMaterial();
        return new PurchasePriceHistoryResponse(
                row.getId(),
                raw.getId(),
                raw.getCode(),
                raw.getName(),
                row.getUnitPrice(),
                row.getEffectiveFrom(),
                row.getEffectiveTo(),
                row.getEffectiveTo() == null,
                row.getNote(),
                row.getCreatedByUserId(),
                createdByName,
                row.getCreatedAt());
    }
}
