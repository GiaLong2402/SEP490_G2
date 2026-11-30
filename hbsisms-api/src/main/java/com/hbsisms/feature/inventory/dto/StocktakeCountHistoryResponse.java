package com.hbsisms.feature.inventory.dto;

import com.hbsisms.feature.inventory.StocktakeCountHistory;
import java.time.Instant;

/** Một dòng snapshot số đếm theo vòng. */
public record StocktakeCountHistoryResponse(
        Long id,
        int roundNo,
        Long lineId,
        int systemQty,
        int countedQty,
        int diff,
        Instant recordedAt,
        String recordedByName) {

    public static StocktakeCountHistoryResponse from(StocktakeCountHistory h) {
        return new StocktakeCountHistoryResponse(
                h.getId(),
                h.getRoundNo(),
                h.getLineId(),
                h.getSystemQty(),
                h.getCountedQty(),
                h.getCountedQty() - h.getSystemQty(),
                h.getRecordedAt(),
                h.getRecordedBy() == null ? null : h.getRecordedBy().getFullName());
    }
}
