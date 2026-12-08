package com.hbsisms.feature.inventory.dto;

import java.math.BigDecimal;

/**
 * Cộng tiền các phiếu nhập khớp bộ lọc danh sách — dòng cộng cuối bảng.
 *
 * @param amount tổng thực nhận × đơn giá của các phiếu nguyên liệu đã nhập kho
 * @param count số phiếu đã nhập kho được cộng
 */
public record ReceiptTotalResponse(BigDecimal amount, long count) {}
