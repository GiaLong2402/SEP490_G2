package com.hbsisms.feature.supplier.dto;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Trang chi tiết nhà cung cấp: lịch sử mua bán với cửa hàng + độ tin cậy giao hàng.
 *
 * @param receiptCount số phiếu nhập chưa hủy (đã nhập + đang chờ)
 * @param overdueCount phiếu đang chờ đã trễ quá số ngày cho phép
 * @param totalAmount tổng tiền đã mua (thực nhận × đơn giá của các phiếu đã nhập kho)
 */
public record SupplierSummaryResponse(
        SupplierResponse supplier,
        long receiptCount,
        long completedCount,
        long pendingCount,
        long overdueCount,
        long cancelledCount,
        BigDecimal totalAmount,
        Instant firstReceiptAt,
        Instant lastReceiptAt,
        DeliveryStats delivery) {

    /**
     * Thống kê giao hàng trên các phiếu đã có kết quả (sớm / đúng hẹn / trễ, kể cả phiếu hủy vì nhà cung cấp trễ).
     *
     * @param judged số phiếu đã có kết quả giao hàng
     * @param onTimeRate tỷ lệ giao không trễ (sớm + đúng hẹn) / judged, 0..1; trống khi chưa có phiếu nào
     * @param avgLateDays trung bình số ngày trễ của các lần trễ; trống khi chưa trễ lần nào
     * @param shortDelivered số phiếu đã nhập có món nhận thiếu quá mức cho phép, cộng phiếu hủy vì hàng không đạt
     *     hạn dùng
     * @param overDelivered số phiếu đã nhập có món nhận dư quá mức cho phép (chỉ để biết, không ảnh hưởng tỷ lệ)
     * @param fillRate giao đủ số lượng: trung bình các phiếu đã nhập (mỗi phiếu = trung bình thực nhận / số đặt
     *     của từng món, tối đa 100%; phiếu hủy vì hàng không đạt hạn dùng = 0), 0..1; trống khi chưa có phiếu nào
     * @param noDueDate số phiếu đã nhập kho mà không có ngày hẹn giao, nên không tính vào tỷ lệ giao không trễ
     */
    public record DeliveryStats(
            long judged,
            long early,
            long onTime,
            long late,
            long shortDelivered,
            long overDelivered,
            Double onTimeRate,
            Double avgLateDays,
            Double fillRate,
            long noDueDate) {
    }
}
