package com.hbsisms.feature.production.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Chủ duyệt / từ chối hàng hỏng của lệnh. Từ chối bắt buộc có lý do. */
public record DefectReviewRequest(
        @NotNull(message = "Chọn duyệt hoặc từ chối") Boolean approved,
        @Size(max = 500, message = "Lý do tối đa 500 ký tự") String note) {}
