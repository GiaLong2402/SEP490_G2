package com.hbsisms.feature.supplier.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Gợi ý nhà cung cấp cho một nguyên liệu (GET /suppliers/suggestions). Chỉ gợi ý, người dùng tự chọn.
 *
 * @param minReceipts số phiếu tối thiểu với món này mới được xếp hạng
 * @param items đã xếp: tỷ lệ giao không trễ cao trước (bằng nhau thì giá bình quân rẻ hơn trước), cuối cùng
 *     "Chưa đủ dữ liệu"
 */
public record SupplierSuggestionResponse(Long rawMaterialId, int minReceipts, List<Item> items) {

    /** {@code ranked} = được xếp hạng; {@code insufficient} = chưa đủ dữ liệu. */
    public enum Status {
        RANKED, INSUFFICIENT;

        @com.fasterxml.jackson.annotation.JsonValue
        public String code() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    /**
     * Một nhà cung cấp đã từng bán món này.
     *
     * @param receiptCount số phiếu đã nhập kho có món này
     * @param avgPrice giá bình quân theo số lượng của món này từ nhà cung cấp này (giống cột "Bình quân" ở trang
     *     chi tiết nhà cung cấp)
     * @param onTimeRate tỷ lệ giao không trễ trên mọi phiếu của nhà cung cấp (0..1), giống trang chi tiết; trống
     *     khi chưa có phiếu nào có kết quả giao hàng
     */
    public record Item(
            Long supplierId,
            String supplierCode,
            String supplierName,
            Status status,
            long receiptCount,
            BigDecimal avgPrice,
            String unit,
            Double onTimeRate,
            LocalDate lastPurchasedOn) {
    }
}
