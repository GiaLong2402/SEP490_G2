package com.hbsisms.feature.analytics.dto;

import java.math.BigDecimal;

/**
 * One bucket in the revenue / profit chart series. {@code profit} = lãi gộp.
 * {@code orderCount} chỉ đếm đơn hoàn tất; {@code voidRetained} / {@code voidOrderCount} là phần doanh thu
 * từ đơn hủy còn giữ tiền (mất cọc / hoàn một phần) đã nằm trong {@code revenue}.
 */
public record RevenueSeriesPointResponse(
        String period,
        BigDecimal revenue,
        BigDecimal cogs,
        BigDecimal profit,
        BigDecimal marginPct,
        long orderCount,
        BigDecimal overhead,
        BigDecimal netProfit,
        BigDecimal netMarginPct,
        BigDecimal voidRetained,
        long voidOrderCount) {}
