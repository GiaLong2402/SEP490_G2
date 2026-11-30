package com.hbsisms.feature.costing.dto;

import com.hbsisms.feature.costing.ProductionOverheadCategory;
import com.hbsisms.feature.costing.ProductionOverheadLine;
import java.math.BigDecimal;

public record ProductionOverheadLineResponse(
        Long id, ProductionOverheadCategory category, BigDecimal amount, String description) {

    public static ProductionOverheadLineResponse from(ProductionOverheadLine line) {
        return new ProductionOverheadLineResponse(
                line.getId(), line.getCategory(), line.getAmount(), line.getDescription());
    }
}
