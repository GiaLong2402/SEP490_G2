package com.hbsisms.feature.production;

import com.hbsisms.common.exception.ApiException;
import com.hbsisms.feature.production.dto.FinishedPackInput;
import com.hbsisms.feature.production.dto.ProductionOrderCompleteRequest;
import java.math.BigDecimal;
import java.text.Normalizer;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Chủ đã từ chối hàng hỏng thì kho phải sửa đúng chỗ bị chê mới gửi lại được.
 * Lý do từ chối lưu dạng "Lý do chọn nhanh" hoặc "Lý do chọn nhanh: ghi chú" (chữ khớp defectReject.ts của web nội bộ).
 */
final class DefectResubmitRule {

    static final String PHOTO = "Ảnh không rõ / không đúng";
    static final String QUANTITY = "Số lượng không khớp ảnh";
    static final String VAGUE_REASON = "Lý do chưa cụ thể";
    private static final List<String> QUICK_REASONS =
            List.of(PHOTO, QUANTITY, "Tỷ lệ hỏng bất thường", VAGUE_REASON, "Vẫn đóng gói lại được");

    private static final Set<String> VAGUE = Set.of(
            "hỏng", "bị hỏng", "hàng hỏng", "khay hỏng", "hỏng khay", "hư", "bị hư", "hư hỏng", "bị hư hỏng",
            "lỗi", "bị lỗi", "hàng lỗi");

    private DefectResubmitRule() {
    }

    /** Chọn nhanh một lý do mà không ghi chú thêm → kho không biết phải xử lý thế nào. */
    static boolean missingNote(String rejectReason) {
        return QuickReasons.missingNote(rejectReason, QUICK_REASONS);
    }

    static void check(String rejectReason, ProductionOrderCompleteRequest before, ProductionOrderCompleteRequest now) {
        boolean qtyChanged = !sameQty(before.actualQty(), now.actualQty())
                || !sameQty(before.defectQty(), now.defectQty())
                || !packQty(before.packs()).equals(packQty(now.packs()));
        boolean reasonChanged = !plain(before.defectReason()).equals(plain(now.defectReason()));
        Set<String> oldPhotos = photos(before);
        Set<String> newPhotos = photos(now);
        boolean hasNewPhoto = !oldPhotos.containsAll(newPhotos);

        if (!qtyChanged && !reasonChanged && oldPhotos.equals(newPhotos)) {
            throw ApiException.badRequest("Chưa có thay đổi so với lần bị từ chối");
        }
        if (QuickReasons.is(rejectReason, PHOTO) && !hasNewPhoto) {
            throw ApiException.badRequest("Cần ít nhất 1 ảnh mới");
        }
        if (QuickReasons.is(rejectReason, QUANTITY) && !qtyChanged && !hasNewPhoto) {
            throw ApiException.badRequest("Cần sửa số khay hoặc thêm ảnh mới");
        }
        if (QuickReasons.is(rejectReason, VAGUE_REASON)
                && (!reasonChanged || VAGUE.contains(plain(now.defectReason())))) {
            throw ApiException.badRequest("Cần ghi rõ hơn lý do hỏng");
        }
    }

    private static boolean sameQty(BigDecimal a, BigDecimal b) {
        return zeroIfNull(a).compareTo(zeroIfNull(b)) == 0;
    }

    private static BigDecimal zeroIfNull(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

    private static Map<Long, BigDecimal> packQty(List<FinishedPackInput> packs) {
        Map<Long, BigDecimal> result = new TreeMap<>();
        for (FinishedPackInput pack : packs == null ? List.<FinishedPackInput>of() : packs) {
            result.put(pack.variantId(), pack.qty().stripTrailingZeros());
        }
        return result;
    }

    private static Set<String> photos(ProductionOrderCompleteRequest request) {
        return request.defectProofImageUrls() == null ? Set.of() : new HashSet<>(request.defectProofImageUrls());
    }

    private static String plain(String text) {
        return text == null
                ? ""
                : Normalizer.normalize(text, Normalizer.Form.NFC)
                        .toLowerCase(Locale.ROOT)
                        .replaceAll("[\\s.!…]+$", "")
                        .replaceAll("\\s+", " ")
                        .trim();
    }
}
