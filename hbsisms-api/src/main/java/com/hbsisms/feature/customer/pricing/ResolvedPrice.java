package com.hbsisms.feature.customer.pricing;

import com.hbsisms.feature.sales.PriceBasis;
import java.math.BigDecimal;

/**
 * Kết quả {@link PriceResolver}: giá / khay + nguồn giá.
 *
 * <p>{@code listUnitPrice} / {@code discountPercent} chỉ có khi nguồn là bậc số lượng — dùng để UI
 * hiện niêm yết và % giảm (giá {@code unitPrice} đã trừ %).
 */
public record ResolvedPrice(
        BigDecimal unitPrice,
        PriceBasis priceBasis,
        BigDecimal listUnitPrice,
        BigDecimal discountPercent) {

    public ResolvedPrice(BigDecimal unitPrice, PriceBasis priceBasis) {
        this(unitPrice, priceBasis, null, null);
    }
}
