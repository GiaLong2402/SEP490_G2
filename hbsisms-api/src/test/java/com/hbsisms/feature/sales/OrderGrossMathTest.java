package com.hbsisms.feature.sales;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.hbsisms.feature.payment.PaymentStatus;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

class OrderGrossMathTest {

    @Test
    void prefersFinalUnitCostAndSumsOrderGross() {
        SalesOrderLine provisional = line(new BigDecimal("100000"), new BigDecimal("40000"), null, 2);
        SalesOrderLine finalized = line(new BigDecimal("200000"), new BigDecimal("50000"), new BigDecimal("45000"), 1);
        SalesOrderLine noCost = line(new BigDecimal("80000"), null, null, 1);

        assertEquals(0, new BigDecimal("80000").compareTo(OrderGrossMath.lineCogs(provisional)));
        assertEquals(0, new BigDecimal("20000").compareTo(OrderGrossMath.lineGross(provisional)));
        assertEquals(0, new BigDecimal("45000").compareTo(OrderGrossMath.lineCogs(finalized)));
        assertEquals(0, new BigDecimal("155000").compareTo(OrderGrossMath.lineGross(finalized)));
        assertEquals(0, BigDecimal.ZERO.compareTo(OrderGrossMath.lineCogs(noCost)));
        assertEquals(0, new BigDecimal("80000").compareTo(OrderGrossMath.lineGross(noCost)));

        OrderGrossMath.Totals totals = OrderGrossMath.totals(List.of(provisional, finalized, noCost));
        assertEquals(0, new BigDecimal("125000").compareTo(totals.cogs()));
        assertEquals(0, new BigDecimal("255000").compareTo(totals.grossProfit()));
    }

    @Test
    void recognizedRevenueMatchesSalesReportSql() {
        BigDecimal total = new BigDecimal("288000");
        BigDecimal paidIn = new BigDecimal("139000");
        BigDecimal refund = new BigDecimal("139000");
        assertEquals(
                0,
                BigDecimal.ZERO.compareTo(OrderGrossMath.recognizedRevenue(
                        total, PaymentStatus.REFUNDED, paidIn, refund, BigDecimal.ZERO)));
        assertEquals(
                0,
                new BigDecimal("210000").compareTo(OrderGrossMath.recognizedRevenue(
                        total,
                        PaymentStatus.PARTIAL,
                        new BigDecimal("288000"),
                        new BigDecimal("78000"),
                        new BigDecimal("210000"))));
        assertEquals(
                0,
                total.compareTo(OrderGrossMath.recognizedRevenue(
                        total, PaymentStatus.PAID, total, BigDecimal.ZERO, total)));
        assertEquals(
                0,
                BigDecimal.ZERO.compareTo(OrderGrossMath.scaleToRevenue(
                        new BigDecimal("227000"), total, BigDecimal.ZERO)));
    }

    @Test
    void retainedOnVoidKeepsOnlyCashNotRefunded() {
        BigDecimal deposit = new BigDecimal("2034000");
        assertEquals(
                0,
                deposit.compareTo(OrderGrossMath.retainedOnVoid(
                        PaymentStatus.DEPOSITED, deposit, BigDecimal.ZERO, deposit)));
        assertEquals(
                0,
                BigDecimal.ZERO.compareTo(OrderGrossMath.retainedOnVoid(
                        PaymentStatus.REFUNDED, deposit, deposit, BigDecimal.ZERO)));
        assertEquals(
                0,
                BigDecimal.ZERO.compareTo(OrderGrossMath.retainedOnVoid(
                        PaymentStatus.REFUND_PENDING, deposit, BigDecimal.ZERO, deposit)));
        assertEquals(
                0,
                new BigDecimal("500000").compareTo(OrderGrossMath.retainedOnVoid(
                        PaymentStatus.PAID, new BigDecimal("1500000"), new BigDecimal("1000000"), null)));
        assertEquals(
                0,
                BigDecimal.ZERO.compareTo(OrderGrossMath.retainedOnVoid(
                        PaymentStatus.UNPAID, null, null, null)));
    }

    private static SalesOrderLine line(
            BigDecimal lineTotal, BigDecimal unitCost, BigDecimal finalUnitCost, int qtyKhay) {
        SalesOrderLine line = new SalesOrderLine();
        line.setLineTotal(lineTotal);
        line.setUnitCost(unitCost);
        line.setFinalUnitCost(finalUnitCost);
        line.setQtyKhay(qtyKhay);
        return line;
    }
}
