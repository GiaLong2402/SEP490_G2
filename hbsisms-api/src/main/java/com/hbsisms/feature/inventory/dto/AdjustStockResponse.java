package com.hbsisms.feature.inventory.dto;

/**
 * Kết quả {@code POST /inventory/adjusts} khi chưa trừ/cộng ngay: nhân viên kho gửi yêu cầu, chờ Chủ duyệt.
 * Người có quyền duyệt điều chỉnh trực tiếp thì API trả 204, không có body.
 */
public record AdjustStockResponse(boolean pendingApproval, Long requestId) {
}
