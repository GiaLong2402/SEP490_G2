package com.hbsisms.feature.inventory;

/**
 * Quy định nhập kho nguyên liệu đang cấu hình, để các màn hiện đúng câu chữ.
 *
 * @param qtyTolerance mức lệch số lượng cho phép theo nhóm hàng
 * @param maxLateDays số ngày nhà cung cấp được giao trễ so với ngày hẹn
 * @param minShelfLife số ngày hạn sử dụng tối thiểu phải còn lúc hàng về, theo nhóm hàng
 */
public record RawReceiptRules(QtyTolerance qtyTolerance, int maxLateDays, MinShelfLife minShelfLife) {}
