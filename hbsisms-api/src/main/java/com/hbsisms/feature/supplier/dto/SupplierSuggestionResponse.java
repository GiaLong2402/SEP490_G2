package com.hbsisms.feature.supplier.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Gợi ý nhà cung cấp cho một nguyên liệu (GET /suppliers/suggestions). Chỉ gợi ý, người dùng tự chọn.
 *
 * @param onTimeWeight / priceWeight / fillWeight / minReceipts / lateThreshold cách chấm điểm đang dùng
 * @param items đã xếp: nên chọn trước, rồi "Hay giao trễ", cuối cùng "Chưa đủ dữ liệu"
 */
public record SupplierSuggestionResponse(
        Long rawMaterialId,
        double onTimeWeight,
        double priceWeight,
        double fillWeight,
        int minReceipts,
        double lateThreshold,
        List<Item> items) {

    /** {@code ranked} = được xếp hạng; {@code often_late} = hay giao trễ; {@code insufficient} = chưa đủ dữ liệu. */
    public enum Status {
        RANKED, OFTEN_LATE, INSUFFICIENT;

        @com.fasterxml.jackson.annotation.JsonValue
        public String code() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    /**
     * Một nhà cung cấp đã từng bán món này.
     *
     * @param score 0..100; trống khi chưa đủ dữ liệu
     * @param receiptCount số phiếu đã nhập kho có món này
     * @param avgPrice giá bình quân theo số lượng của món này từ nhà cung cấp này
     * @param priceVsCheapest đắt hơn nhà cung cấp rẻ nhất bao nhiêu (0.1 = 10%); 0 = rẻ nhất
     * @param onTimeRate tỷ lệ giao không trễ trên mọi phiếu của nhà cung cấp (0..1)
     * @param fillRate tỷ lệ giao đủ số lượng trung bình trên mọi phiếu đã nhập (0..1)
     */
    public record Item(
            Long supplierId,
            String supplierCode,
            String supplierName,
            Status status,
            Double score,
            long receiptCount,
            BigDecimal avgPrice,
            String unit,
            double priceVsCheapest,
            Double onTimeRate,
            Double fillRate,
            LocalDate lastPurchasedOn) {
    }
}
