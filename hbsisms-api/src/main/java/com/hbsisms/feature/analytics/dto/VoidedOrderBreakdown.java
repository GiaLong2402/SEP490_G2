package com.hbsisms.feature.analytics.dto;

import java.math.BigDecimal;

/**
 * Cơ cấu đơn hủy / hết hạn trong kỳ: tiền cửa hàng giữ lại khi khách mất cọc (không hoàn) hoặc chỉ được
 * hoàn một phần. {@code collected} = tổng đã thu của mọi đơn hủy (kể cả đơn đã hoàn hết) — mẫu số cho
 * tỉ lệ giữ lại.
 */
public record VoidedOrderBreakdown(
        long forfeitCount,
        BigDecimal forfeitAmount,
        long partialRefundCount,
        BigDecimal partialRefundAmount,
        long fullRefundCount,
        BigDecimal collected) {

    public static final VoidedOrderBreakdown EMPTY =
            new VoidedOrderBreakdown(0L, BigDecimal.ZERO, 0L, BigDecimal.ZERO, 0L, BigDecimal.ZERO);

    public VoidedOrderBreakdown plus(VoidedOrderBreakdown o) {
        return new VoidedOrderBreakdown(
                forfeitCount + o.forfeitCount,
                forfeitAmount.add(o.forfeitAmount),
                partialRefundCount + o.partialRefundCount,
                partialRefundAmount.add(o.partialRefundAmount),
                fullRefundCount + o.fullRefundCount,
                collected.add(o.collected));
    }
}
