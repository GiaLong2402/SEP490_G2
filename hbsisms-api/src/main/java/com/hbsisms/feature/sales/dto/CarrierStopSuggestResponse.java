package com.hbsisms.feature.sales.dto;

import java.math.BigDecimal;

/** Một gợi ý nhà xe + điểm dừng gần khách nhất (màn bắt đầu giao). */
public record CarrierStopSuggestResponse(
        Long carrierId,
        String displayName,
        String phone,
        Long stopId,
        String stopName,
        String stopAddress,
        BigDecimal distanceKm) {}
