package com.hbsisms.feature.sales.dto;

import com.hbsisms.feature.sales.ReturnStatus;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.util.List;

/**
 * Body of PATCH /returns/{id}/status.
 *
 * <p>Khi {@code status=received}: có thể gửi {@code inspections} (cộng tồn tại {@code locationId}).
 * Bỏ trống thì mặc định cộng tồn về vị trí đã xuất của từng dòng.
 *
 * <p>Khi {@code status=refunded}: bắt buộc {@code refundProofUrl} (ảnh bill CK).
 * {@code refundAmount} — bắt buộc với nhận về xe khách; NV giao có thể bỏ trống (dùng % cấu hình).
 * Không gọi PayOS refund API.
 */
public record ReturnStatusRequest(
        @NotNull(message = "status là bắt buộc") ReturnStatus status,
        @Valid List<ReturnInspectLine> inspections,
        String refundProofUrl,
        BigDecimal refundAmount,
        String refundNote) {

    public ReturnStatusRequest(ReturnStatus status) {
        this(status, null, null, null, null);
    }

    public ReturnStatusRequest(ReturnStatus status, List<ReturnInspectLine> inspections) {
        this(status, inspections, null, null, null);
    }

    public ReturnStatusRequest(ReturnStatus status, List<ReturnInspectLine> inspections, String refundProofUrl) {
        this(status, inspections, refundProofUrl, null, null);
    }
}
