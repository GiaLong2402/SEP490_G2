package com.hbsisms.feature.inventory.dto;

import java.util.List;

/** Matches FE {@code VariantStockRow}. */
public record VariantStockRowResponse(
        Long variantId,
        Long productId,
        String sku,
        String packLabel,
        String productName,
        int available,
        int held,
        int quarantine,
        int expired,
        /** Khay khả dụng ở lô còn đủ HSD tối thiểu khi bán — dùng để xét tồn thấp. */
        int sellable,
        boolean isLow,
        List<LotStockRowResponse> lots) {
}
