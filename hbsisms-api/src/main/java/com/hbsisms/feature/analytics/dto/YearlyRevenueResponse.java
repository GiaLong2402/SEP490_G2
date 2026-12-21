package com.hbsisms.feature.analytics.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Báo cáo theo năm: 12 nhãn tháng theo chu kỳ 25→24 (cùng trang "Theo tháng"), kèm cùng kỳ năm trước.
 * Nhãn tháng M của năm Y = {@code [25/(M-1), 24/M]}; tháng 1 bắt đầu 25/12 năm trước.
 */
public record YearlyRevenueResponse(
        int year,
        LocalDate fromDate,
        LocalDate toDate,
        /** 12 tháng của năm đang xem. */
        List<MonthPoint> months,
        /** 12 tháng của năm trước (cùng thứ tự). */
        List<MonthPoint> previousMonths,
        /** Tổng các tháng đã bắt đầu của năm đang xem. */
        MonthPoint total,
        /** Tổng năm trước trên cùng số tháng với {@link #total} (so cùng kỳ, không so năm đầy đủ với năm dở dang). */
        MonthPoint previousTotal,
        /** Số tháng đã bắt đầu (chu kỳ đã mở) của năm đang xem. */
        int elapsedMonths,
        BigDecimal revenueGrowthPct,
        BigDecimal profitGrowthPct,
        BigDecimal netProfitGrowthPct,
        BigDecimal orderCountGrowthPct) {

    /**
     * Một tháng (hoặc tổng khi {@code month = 0}). {@code future} = chu kỳ chưa bắt đầu — chưa có số liệu.
     */
    public record MonthPoint(
            int month,
            LocalDate fromDate,
            LocalDate toDate,
            boolean future,
            BigDecimal revenue,
            BigDecimal cogs,
            BigDecimal profit,
            BigDecimal overhead,
            BigDecimal netProfit,
            long orderCount,
            BigDecimal retainedFromVoided) {}
}
