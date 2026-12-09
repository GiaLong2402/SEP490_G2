package com.hbsisms.feature.analytics.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** Cancel-reason mix + average processing / cancel hours. */
public record OrderCancelAnalyticsResponse(
        LocalDate fromDate,
        LocalDate toDate,
        long totalCancelled,
        List<CancelReasonShareResponse> reasons,
        BigDecimal avgCompleteHours,
        BigDecimal avgCancelHours) {}
