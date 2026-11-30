package com.hbsisms.feature.costing.dto;

import com.hbsisms.feature.costing.ProductionOverheadLine;
import com.hbsisms.feature.costing.ProductionOverheadMonth;
import com.hbsisms.feature.costing.ProductionOverheadService;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;

public record ProductionOverheadMonthResponse(
        Long id,
        String yearMonth,
        String note,
        BigDecimal totalAmount,
        List<ProductionOverheadLineResponse> lines,
        /** Ngày bắt đầu chu kỳ chốt (25 tháng trước). */
        LocalDate cycleStart,
        /** Ngày chốt exclusive (25 tháng nhãn). */
        LocalDate cycleEnd,
        Instant createdAt,
        Instant updatedAt) {

    public static ProductionOverheadMonthResponse summary(ProductionOverheadMonth month) {
        return of(month, false);
    }

    public static ProductionOverheadMonthResponse detail(ProductionOverheadMonth month) {
        return of(month, true);
    }

    private static ProductionOverheadMonthResponse of(ProductionOverheadMonth month, boolean withLines) {
        BigDecimal total = BigDecimal.ZERO;
        for (ProductionOverheadLine line : month.getLines()) {
            if (line.getAmount() != null) {
                total = total.add(line.getAmount());
            }
        }
        List<ProductionOverheadLineResponse> lines =
                withLines
                        ? month.getLines().stream().map(ProductionOverheadLineResponse::from).toList()
                        : List.of();
        YearMonth label = YearMonth.parse(month.getYearMonth());
        return new ProductionOverheadMonthResponse(
                month.getId(),
                month.getYearMonth(),
                month.getNote(),
                total,
                lines,
                ProductionOverheadService.cycleStart(label),
                ProductionOverheadService.cycleEndExclusive(label),
                month.getCreatedAt(),
                month.getUpdatedAt());
    }
}
