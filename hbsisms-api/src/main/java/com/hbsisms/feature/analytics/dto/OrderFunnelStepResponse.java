package com.hbsisms.feature.analytics.dto;

import java.math.BigDecimal;

/** One lifecycle step: orders that ever reached this event type. */
public record OrderFunnelStepResponse(
        String step, long reachedCount, BigDecimal conversionFromPreviousPct) {}
