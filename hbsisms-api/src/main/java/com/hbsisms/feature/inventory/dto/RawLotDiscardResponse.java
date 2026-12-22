package com.hbsisms.feature.inventory.dto;

/**
 * Kết quả bỏ lô: Chủ / Quản trị bỏ ngay ({@code pendingApproval=false}, kèm {@code lot} sau khi trừ);
 * nhân viên kho tạo yêu cầu chờ Chủ duyệt ({@code pendingApproval=true}, kèm {@code requestId}).
 */
public record RawLotDiscardResponse(boolean pendingApproval, Long requestId, RawMaterialLotResponse lot) {}
