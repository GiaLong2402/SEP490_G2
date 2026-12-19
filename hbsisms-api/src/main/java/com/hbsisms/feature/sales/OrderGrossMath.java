package com.hbsisms.feature.sales;

import com.hbsisms.feature.payment.PaymentStatus;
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

    /**
     * Doanh thu nhận diện — khớp {@code SalesOrderRepository#aggregateCompletedRevenue}:
     * {@code total − hoàn SUCCESS}; đơn {@code REFUNDED} = IN − REFUND (cọc giữ lại).
     */
    public static BigDecimal recognizedRevenue(
            BigDecimal total,
            PaymentStatus paymentStatus,
            BigDecimal paidIn,
            BigDecimal refunded,
            BigDecimal storedPaidAmount) {
        BigDecimal t = nz(total);
        BigDecimal refund = nz(refunded);
        BigDecimal in = nz(paidIn);
        if (paymentStatus == PaymentStatus.REFUNDED) {
            if (refund.signum() > 0) {
                return in.subtract(refund).max(ZERO);
            }
            return nz(storedPaidAmount);
        }
        return t.subtract(refund).max(ZERO);
    }

    /** Đơn hủy / hết hạn — không giao hàng nên không có giá vốn. */
    public static boolean isVoided(OrderState state) {
        return state == OrderState.CANCELLED || state == OrderState.EXPIRED;
    }

    /**
     * Tiền cửa hàng giữ lại khi đơn hủy: {@code IN − REFUND} (cọc/tiền mất), {@code REFUND_PENDING} = 0
     * vì còn nợ hoàn khách.
     */
    public static BigDecimal retainedOnVoid(
            PaymentStatus paymentStatus,
            BigDecimal paidIn,
            BigDecimal refunded,
            BigDecimal storedPaidAmount) {
        if (paymentStatus == PaymentStatus.REFUND_PENDING) {
            return ZERO;
        }
        BigDecimal in = nz(paidIn).signum() > 0 ? nz(paidIn) : nz(storedPaidAmount);
        return in.subtract(nz(refunded)).max(ZERO);
    }

    public static BigDecimal scaleToRevenue(BigDecimal amount, BigDecimal total, BigDecimal revenue) {
        BigDecimal t = nz(total);
        if (t.signum() <= 0) {
            return ZERO;
        }
        return nz(amount).multiply(nz(revenue)).divide(t, 2, RoundingMode.HALF_UP);
    }

    private static BigDecimal nz(BigDecimal v) {
        return v == null ? ZERO : v.setScale(2, RoundingMode.HALF_UP);
    }
}
