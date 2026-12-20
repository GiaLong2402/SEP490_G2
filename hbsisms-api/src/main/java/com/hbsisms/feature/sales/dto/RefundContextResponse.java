package com.hbsisms.feature.sales.dto;

import java.math.BigDecimal;

/**
 * GET /payments/refund-context — dữ liệu cho popup hoàn tiền dùng chung.
 *
 * <p>{@code pendingReturn}: phiếu trả mà lần hoàn này phải theo (null = hoàn không theo phiếu).
 * {@code blockedReason}: khác null thì không được hoàn (FE khóa nút).
 */
public record RefundContextResponse(
        Long orderId,
        String orderCode,
        String customerName,
        BigDecimal paidIn,
        BigDecimal refunded,
        BigDecimal netPaid,
        ReturnListItemResponse pendingReturn,
        String blockedReason) {}
