package com.hbsisms.feature.inventory.dto;

import java.math.BigDecimal;
import java.time.Instant;

/** Yêu cầu nhập kho phiếu NVL đang chờ Chủ duyệt: dữ liệu nhân viên kho đã khai, để Chủ xem lại trước khi duyệt. */
public record RawReceiptCompletionRequestResponse(
        Long requestId,
        String requestedByName,
        Instant requestedAt,
        BigDecimal totalAmount,
        RawReceiptCompleteRequest declared) {}
