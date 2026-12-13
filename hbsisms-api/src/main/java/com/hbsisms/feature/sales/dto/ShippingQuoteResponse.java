package com.hbsisms.feature.sales.dto;

import com.hbsisms.feature.sales.DeliveryFeeHandler;
import com.hbsisms.feature.sales.ShippingFeePayer;
import java.math.BigDecimal;

/** Kết quả GET /shipping/quote — web khách và form nhân viên dùng chung. */
public record ShippingQuoteResponse(
        BigDecimal distanceKm,
        boolean distanceEstimated,
        boolean inFreeShipZone,
        boolean allowed,
        String blockReason,
        BigDecimal fee,
        BigDecimal feeBeforeWaiver,
        boolean waived,
        BigDecimal waivedAmount,
        ShippingFeePayer payer,
        String notice,
        DeliveryFeeHandler handler,
        boolean customerPaysCarrier,
        /** Địa chỉ dùng để tính km (chỉ điền khi báo giá theo địa chỉ khách). */
        Long addressId,
        String addressText,
        /**
         * Vì sao chọn địa chỉ này cho yêu cầu đặt số lượng lớn: {@code SHIP_ADDRESS} (khách chọn),
         * {@code MATCHED_TEXT} (khớp chữ địa chỉ liên hệ), {@code DEFAULT} (không khớp → địa chỉ mặc định).
         */
        String addressBasis) {

    public ShippingQuoteResponse(
            BigDecimal distanceKm,
            boolean distanceEstimated,
            boolean inFreeShipZone,
            boolean allowed,
            String blockReason,
            BigDecimal fee,
            BigDecimal feeBeforeWaiver,
            boolean waived,
            BigDecimal waivedAmount,
            ShippingFeePayer payer,
            String notice,
            DeliveryFeeHandler handler,
            boolean customerPaysCarrier) {
        this(
                distanceKm,
                distanceEstimated,
                inFreeShipZone,
                allowed,
                blockReason,
                fee,
                feeBeforeWaiver,
                waived,
                waivedAmount,
                payer,
                notice,
                handler,
                customerPaysCarrier,
                null,
                null,
                null);
    }

    public ShippingQuoteResponse withAddress(Long id, String text, String basis) {
        return new ShippingQuoteResponse(
                distanceKm,
                distanceEstimated,
                inFreeShipZone,
                allowed,
                blockReason,
                fee,
                feeBeforeWaiver,
                waived,
                waivedAmount,
                payer,
                notice,
                handler,
                customerPaysCarrier,
                id,
                text,
                basis);
    }
}
