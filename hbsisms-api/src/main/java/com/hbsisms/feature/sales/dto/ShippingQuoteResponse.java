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
        boolean requiresManualQuote) {}
