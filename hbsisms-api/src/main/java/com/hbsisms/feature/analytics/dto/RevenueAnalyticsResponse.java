package com.hbsisms.feature.analytics.dto;

import com.hbsisms.feature.analytics.AnalyticsGroupBy;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Totals + time series for COMPLETED-order revenue / COGS / profit, plus comparison vs previous
 * equal-length period. {@code profit} = lãi gộp. {@code netProfit} = gộp − OH kỳ (− phí giao thực tế);
 * OH không hấp thụ vào vốn đơn. {@code overheadEmbeddedInCogs} luôn false (giữ field tương thích FE).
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
        /** Deprecated nghiệp vụ: luôn false — OH trừ lãi ròng kỳ, không embed vào COGS. */
        boolean overheadEmbeddedInCogs,
        /** Phần {@code revenue}/{@code profit} là tiền giữ lại từ đơn hủy / hết hạn (cọc mất, không hoàn). */
        BigDecimal retainedFromVoided,
        /** Tách {@code retainedFromVoided} theo mất cọc / hoàn một phần + số đơn hoàn hết. */
        VoidedOrderBreakdown voidedBreakdown) {}
