package com.hbsisms.feature.analytics.dto;

import java.math.BigDecimal;

/** Share of one normalized cancel/expire reason. */
public record CancelReasonShareResponse(String reason, long count, BigDecimal ratePct) {}
