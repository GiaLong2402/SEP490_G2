package com.hbsisms.feature.analytics.dto;

import com.hbsisms.feature.analytics.AnalyticsGroupBy;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Totals + time series for COMPLETED-order revenue / COGS / profit, plus comparison vs previous
 * equal-length period. {@code profit} = lãi gộp. {@code netProfit}: kỳ OPEN = gộp − OH; kỳ CLOSED =
 * bằng gộp (OH đã gồm trong COGS chốt) — xem {@code overheadEmbeddedInCogs}.
 */
public record RevenueAnalyticsResponse(
        LocalDate fromDate,
        LocalDate toDate,
        AnalyticsGroupBy groupBy,
        BigDecimal revenue,
        BigDecimal cogs,
        BigDecimal profit,
        BigDecimal marginPct,
        long orderCount,
        List<RevenueSeriesPointResponse> series,
        LocalDate previousFrom,
        LocalDate previousTo,
        BigDecimal previousRevenue,
        BigDecimal previousProfit,
        long previousOrderCount,
        BigDecimal revenueGrowthPct,
        BigDecimal profitGrowthPct,
        BigDecimal orderCountGrowthPct,
        BigDecimal overhead,
        BigDecimal netProfit,
        BigDecimal netMarginPct,
        BigDecimal previousOverhead,
        BigDecimal previousNetProfit,
        BigDecimal netProfitGrowthPct,
        /** true = khoảng hiện tại nằm trọn kỳ giá vốn CLOSED — không trừ OH lần 2. */
        boolean overheadEmbeddedInCogs) {}
