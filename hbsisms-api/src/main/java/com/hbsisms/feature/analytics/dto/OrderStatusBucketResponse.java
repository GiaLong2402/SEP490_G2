package com.hbsisms.feature.analytics.dto;

import java.math.BigDecimal;

/** One display bucket for current order-state distribution. */
public record OrderStatusBucketResponse(
        String bucket, long count, BigDecimal ratePct) {}
