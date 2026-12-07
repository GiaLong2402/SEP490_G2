package com.hbsisms.feature.inventory.dto;

import com.hbsisms.feature.inventory.DeliveryStatus;
import java.time.LocalDate;

/**
 * Tình trạng giao hàng của nhà cung cấp trên phiếu nhập nguyên liệu.
 *
 * @param status trống khi phiếu không có ngày hẹn, hoặc cửa hàng tự hủy phiếu
 * @param days sớm / trễ / quá hẹn bao nhiêu ngày; với {@code waiting} là còn bao nhiêu ngày tới hẹn
 * @param dueDate ngày hẹn dùng để tính sớm / trễ (ngày hẹn ban đầu)
 * @param shortDelivered đã nhập kho nhưng có dòng nhận ít hơn dự kiến
 */
public record ReceiptDeliveryResponse(
        DeliveryStatus status,
        Integer days,
        LocalDate dueDate,
        LocalDate deliveredOn,
        int rescheduleCount,
        String rescheduleNote,
        boolean shortDelivered) {
}
