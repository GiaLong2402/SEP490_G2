package com.hbsisms.feature.inventory;

/**
 * Quy định nhập kho nguyên liệu đang cấu hình, để các màn hiện đúng câu chữ.
 *
 * @param qtyTolerance mức lệch số lượng cho phép theo nhóm hàng
 * @param maxLateDays số ngày nhà cung cấp được giao trễ so với ngày hẹn
 * @param minShelfLife phần hạn sử dụng tối thiểu nên còn lúc hàng về, ví dụ {@code "1/3"}
 */
public record RawReceiptRules(QtyTolerance qtyTolerance, int maxLateDays, String minShelfLife) {}
