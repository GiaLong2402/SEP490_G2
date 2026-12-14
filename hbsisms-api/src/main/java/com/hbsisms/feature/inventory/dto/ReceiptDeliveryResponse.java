package com.hbsisms.feature.inventory.dto;

import com.hbsisms.feature.inventory.DeliveryStatus;
import java.time.LocalDate;

/**
 * Tình trạng giao hàng của nhà cung cấp trên phiếu nhập nguyên liệu.
 *
 * @param status trống khi phiếu không có ngày hẹn, hoặc hủy vì lý do của cửa hàng
 * @param days sớm / trễ / quá hẹn bao nhiêu ngày; với {@code waiting} là còn bao nhiêu ngày tới hẹn, số âm = đã trễ
 *     nhưng còn trong số ngày cho phép
 * @param dueDate ngày hẹn giao, mốc tính sớm / trễ
 * @param shortDelivered đã nhập kho nhưng có dòng nhận thiếu quá mức cho phép
 * @param shortPending giao thiếu và còn chờ Chủ chọn lập phiếu bù hoặc chấp nhận thiếu
 * @param overDelivered đã nhập kho và có dòng nhận dư quá mức cho phép
 * @param minShelfLife phần hạn sử dụng tối thiểu nên còn lúc hàng về, ví dụ {@code "1/3"}
 */
public record ReceiptDeliveryResponse(
        DeliveryStatus status,
        Integer days,
        LocalDate dueDate,
        LocalDate deliveredOn,
        boolean shortDelivered,
        boolean shortPending,
        boolean overDelivered,
        String minShelfLife) {
}
