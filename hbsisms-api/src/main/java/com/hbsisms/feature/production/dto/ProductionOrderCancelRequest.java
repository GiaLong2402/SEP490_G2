package com.hbsisms.feature.production.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Hủy lệnh sản xuất: ai hủy cũng phải ghi lý do. */
public record ProductionOrderCancelRequest(
        @NotBlank(message = "Vui lòng ghi lý do hủy lệnh")
                @Size(max = 600, message = "Lý do tối đa 600 ký tự")
                String reason) {}
