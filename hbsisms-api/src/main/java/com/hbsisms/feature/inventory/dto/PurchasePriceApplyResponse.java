package com.hbsisms.feature.inventory.dto;

import java.math.BigDecimal;

public record PurchasePriceApplyResponse(
        PurchasePriceHistoryResponse price,
        boolean revalued,
        BigDecimal qtyOnHand,
        BigDecimal previousAvgUnitCost,
        BigDecimal newAvgUnitCost,
        BigDecimal valueDelta) {}
