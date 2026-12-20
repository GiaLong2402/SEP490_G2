package com.hbsisms.feature.payment.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Body PATCH /payments/{id}/refund-proof — đính kèm / đổi ảnh bill hoàn tiền (Cloudinary URL). */
public record PaymentProofRequest(
        @NotBlank(message = "Vui lòng đính kèm ảnh bill hoàn tiền")
        @Size(max = 1000, message = "URL minh chứng quá dài")
        String proofUrl) {}
