package com.hbsisms.feature.production.dto;

import jakarta.validation.constraints.NotEmpty;
import java.util.List;

/** Body PATCH /production-orders/{id}/defect-proof — đính kèm / cập nhật ảnh minh chứng hỏng. */
public record DefectProofRequest(
        @NotEmpty(message = "Cần ít nhất một ảnh minh chứng hỏng") List<String> defectProofImageUrls) {}
