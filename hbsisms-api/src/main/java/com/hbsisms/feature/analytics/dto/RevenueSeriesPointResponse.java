package com.hbsisms.feature.analytics.dto;

import java.math.BigDecimal;

/** One bucket in the revenue / profit chart series. {@code profit} = lãi gộp. */
public record RevenueSeriesPointResponse(
        String period,
        BigDecimal revenue,
        BigDecimal cogs,
        BigDecimal profit,
        BigDecimal marginPct,
        long orderCount,
        BigDecimal overhead,
        BigDecimal netProfit,
        BigDecimal netMarginPct) {}
