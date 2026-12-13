package com.hbsisms.feature.production.dto;

import com.hbsisms.feature.production.DefectReviewStatus;
import com.hbsisms.feature.production.ProductionOrder;
import com.hbsisms.feature.user.AppUser;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** Lần báo có hàng hỏng kho gửi Chủ duyệt (số liệu đúng như lúc gửi). */
public record DefectReviewResponse(
        DefectReviewStatus status,
        /** Quy đổi khay 1 kg, cùng đơn vị với plannedQty. */
        BigDecimal actualQty,
        BigDecimal defectQty,
        String defectReason,
        List<String> defectProofImageUrls,
        LocalDate finishedDate,
        /** Số khay đạt thật theo từng quy cách. */
        List<FinishedPackInput> packs,
        String submittedByName,
        Instant submittedAt,
        String reviewedByName,
        Instant reviewedAt,
        String rejectReason) {

    public static DefectReviewResponse from(ProductionOrder order) {
        ProductionOrderCompleteRequest sent = order.getDefectSubmission();
        if (order.getDefectReviewStatus() == null || sent == null) {
            return null;
        }
        return new DefectReviewResponse(
                order.getDefectReviewStatus(),
                sent.actualQty(),
                sent.defectQty(),
                sent.defectReason(),
                sent.defectProofImageUrls() == null ? List.of() : sent.defectProofImageUrls(),
                sent.finishedDate(),
                sent.packs() == null ? List.of() : sent.packs(),
                name(order.getDefectSubmittedBy()),
                order.getDefectSubmittedAt(),
                name(order.getDefectReviewedBy()),
                order.getDefectReviewedAt(),
                order.getDefectRejectReason());
    }

    private static String name(AppUser user) {
        return user == null ? null : user.getFullName();
    }
}
