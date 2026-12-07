package com.hbsisms.feature.supplier;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Cách chấm điểm gợi ý nhà cung cấp khi lập phiếu nhập. Bound from {@code app.supplier-suggestion.*}.
 *
 * @param onTimeWeight điểm tối đa cho tỷ lệ giao không trễ
 * @param priceWeight điểm tối đa cho giá (rẻ nhất được trọn điểm)
 * @param fillWeight điểm tối đa cho tỷ lệ giao đủ số lượng
 * @param minReceipts số phiếu tối thiểu với món đó mới xếp hạng; ít hơn = "Chưa đủ dữ liệu"
 * @param lateThreshold tỷ lệ giao không trễ dưới mức này (0..1) = "Hay giao trễ", xếp sau
 */
@ConfigurationProperties(prefix = "app.supplier-suggestion")
public record SupplierSuggestionProperties(
        Double onTimeWeight, Double priceWeight, Double fillWeight, Integer minReceipts, Double lateThreshold) {

    public SupplierSuggestionProperties {
        onTimeWeight = onTimeWeight == null ? 50 : onTimeWeight;
        priceWeight = priceWeight == null ? 30 : priceWeight;
        fillWeight = fillWeight == null ? 20 : fillWeight;
        minReceipts = minReceipts == null ? 3 : minReceipts;
        lateThreshold = lateThreshold == null ? 0.7 : lateThreshold;
    }
}
