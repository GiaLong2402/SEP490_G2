package com.hbsisms.feature.sales;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Collection;

/** Lãi gộp dòng/đơn — khớp SQL analytics / {@code SalesOrderRepository#aggregateGrossByOrderIds}. */
public final class OrderGrossMath {

    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);

    private OrderGrossMath() {}

    public static BigDecimal unitCostOf(SalesOrderLine line) {
        if (line.getFinalUnitCost() != null) {
            return line.getFinalUnitCost();
        }
        if (line.getUnitCost() != null) {
            return line.getUnitCost();
        }
        return BigDecimal.ZERO;
    }

    public static BigDecimal lineCogs(SalesOrderLine line) {
        return unitCostOf(line).multiply(BigDecimal.valueOf(line.getQtyKhay()));
    }

    public static BigDecimal lineGross(SalesOrderLine line) {
        BigDecimal total = line.getLineTotal() == null ? BigDecimal.ZERO : line.getLineTotal();
        return total.subtract(lineCogs(line));
    }

    public static Totals totals(Collection<SalesOrderLine> lines) {
        BigDecimal cogs = ZERO;
        BigDecimal gross = ZERO;
        if (lines == null || lines.isEmpty()) {
            return new Totals(ZERO, ZERO);
        }
        for (SalesOrderLine line : lines) {
            BigDecimal lineCogs = lineCogs(line);
            cogs = cogs.add(lineCogs);
            BigDecimal total = line.getLineTotal() == null ? BigDecimal.ZERO : line.getLineTotal();
            gross = gross.add(total.subtract(lineCogs));
        }
        return new Totals(cogs, gross);
    }

    public record Totals(BigDecimal cogs, BigDecimal grossProfit) {}
}
