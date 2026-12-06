package com.hbsisms.feature.costing.dto;

import com.hbsisms.feature.costing.CostItemType;
import com.hbsisms.feature.costing.CostMovement;
import com.hbsisms.feature.costing.CostMovementDirection;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

public record CostMovementResponse(
        Long id,
        Instant movedAt,
        LocalDate docDate,
        CostItemType itemType,
        Long itemId,
        CostMovementDirection direction,
        BigDecimal qty,
        BigDecimal unitCost,
        BigDecimal value,
        BigDecimal avgAfter,
        BigDecimal qtyAfter,
        BigDecimal valueAfter,
        String refType,
        Long refId,
        Long periodId) {

    public static CostMovementResponse from(CostMovement m) {
        return new CostMovementResponse(
                m.getId(),
                m.getMovedAt(),
                m.getDocDate(),
                m.getItemType(),
                m.getItemId(),
                m.getDirection(),
                m.getQty(),
                m.getUnitCost(),
                m.getValue(),
                m.getAvgAfter(),
                m.getQtyAfter(),
                m.getValueAfter(),
                m.getRefType(),
                m.getRefId(),
                m.getPeriodId());
    }
}
