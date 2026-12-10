package com.hbsisms.feature.sales.dto;

import com.hbsisms.feature.sales.DeliveryFailureReason;
import com.hbsisms.feature.sales.DeliveryState;
import com.hbsisms.feature.sales.ShipperType;
import java.math.BigDecimal;
import java.util.List;

/**
 * Body {@code PATCH /deliveries/{id}}.
 * Bắt đầu giao: shipperType + shipperName (giao tận nơi).
 * Đã giao: proofImageUrls (bắt buộc, Cloudinary) + actualCost (tuỳ chọn).
 * Thất bại: failureReason (+ note khi OTHER).
 */
public record DeliveryUpdateRequest(
        DeliveryState state,
        String note,
        ShipperType shipperType,
        String shipperName,
        BigDecimal actualCost,
        DeliveryFailureReason failureReason,
        List<String> proofImageUrls) {

    /** Tương thích body cũ chỉ có state + note. */
    public DeliveryUpdateRequest(DeliveryState state, String note) {
        this(state, note, null, null, null, null, null);
    }
}
