package com.hbsisms.feature.analytics.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** Status distribution + funnel conversion for orders in a date range. */
public record OrderFunnelAnalyticsResponse(
        LocalDate fromDate,
        LocalDate toDate,
        long totalOrders,
        BigDecimal successRate,
        BigDecimal cancelRate,
        List<OrderStatusBucketResponse> statusBuckets,
        List<OrderFunnelStepResponse> funnelSteps) {}
