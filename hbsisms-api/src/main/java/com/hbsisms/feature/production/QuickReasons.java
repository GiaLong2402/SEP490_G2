package com.hbsisms.feature.production;

import java.util.List;

/**
 * Lý do chọn nhanh trên web nội bộ, lưu dạng "Lý do: ghi chú". Chọn "Khác" thì chỉ lưu lời tự ghi.
 * Chữ phải khớp defectReject.ts và cancelReasons.ts.
 */
final class QuickReasons {

    static final String CUSTOMER_ORDER_GONE = "Đơn của khách bị hủy hoặc thay đổi";

    static final List<String> CANCEL_ORDER = List.of(
            CUSTOMER_ORDER_GONE,
            "Tạo trùng / tạo nhầm (sai sản phẩm, sai quy cách)",
            "Kho thành phẩm còn đủ, không cần làm");

    private QuickReasons() {
    }

    static boolean is(String text, String quickReason) {
        return text != null && (text.equals(quickReason) || text.startsWith(quickReason + ":"));
    }

    /** Chỉ chọn lý do nhanh mà không ghi chú thêm. */
    static boolean missingNote(String text, List<String> quickReasons) {
        String value = text.trim();
        return quickReasons.stream().anyMatch(quick -> is(value, quick) && value.length() <= quick.length() + 1);
    }
}
