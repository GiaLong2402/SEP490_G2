package com.hbsisms.feature.inventory.dto;

import java.math.BigDecimal;
import java.time.LocalDate;

public record PurchasePriceAsOfResponse(
        Long rawMaterialId,
        LocalDate asOf,
        BigDecimal unitPrice,
        Long historyId,
        boolean found) {}
