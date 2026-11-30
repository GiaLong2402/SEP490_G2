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
 * <p>Khi {@code status=refunded}: {@code refundAmount} tùy chọn — số đã hoàn ngoài hệ thống
 * (mặc định = amount phiếu). Không gọi PayOS refund API.
 */
public record ReturnStatusRequest(
        @NotNull(message = "status là bắt buộc") ReturnStatus status,
        @Valid List<ReturnInspectLine> inspections,
        BigDecimal refundAmount) {

    public ReturnStatusRequest(ReturnStatus status) {
        this(status, null, null);
    }

    public ReturnStatusRequest(ReturnStatus status, List<ReturnInspectLine> inspections) {
        this(status, inspections, null);
    }
}
