package com.hbsisms.feature.sales.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Body PATCH /returns/{id}/refund-proof — đính kèm / cập nhật ảnh bill CK (Cloudinary URL). */
public record RefundProofRequest(
        @NotBlank(message = "Vui lòng đính kèm ảnh bill chuyển khoản hoàn tiền")
        @Size(max = 1000, message = "URL minh chứng quá dài")
        String refundProofUrl) {}
