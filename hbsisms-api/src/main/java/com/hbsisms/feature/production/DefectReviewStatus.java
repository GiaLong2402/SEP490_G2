package com.hbsisms.feature.production;

import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Locale;

/** Chủ duyệt hàng hỏng của lệnh sản xuất. Trống = lệnh không có lần gửi duyệt nào. */
public enum DefectReviewStatus {
    /** Kho đã gửi, cả lệnh chờ Chủ duyệt. */
    PENDING,
    /** Chủ từ chối, kho sửa rồi gửi lại. */
    REJECTED,
    /** Chủ đã duyệt, lệnh đi tiếp sang chờ nhập kho. */
    APPROVED;

    @JsonValue
    public String code() {
        return name().toLowerCase(Locale.ROOT);
    }
}
