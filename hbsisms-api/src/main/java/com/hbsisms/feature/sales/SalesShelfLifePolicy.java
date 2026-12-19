package com.hbsisms.feature.sales;

import java.time.LocalDate;

/**
 * Hạn sử dụng tối thiểu của lô khi giữ / giao / bán, áp dụng mọi kênh (web, quầy, Sales): chỉ dùng lô
 * còn ít nhất {@code minDays} ngày tính tới ngày mốc. Lô dưới ngưỡng coi như không bán được.
 */
public final class SalesShelfLifePolicy {

    private SalesShelfLifePolicy() {}

    /** HSD nhỏ nhất được chấp nhận ({@code expDate >= kết quả}). */
    public static LocalDate minExpDate(LocalDate baseDate, int minDays) {
        return baseDate.plusDays(Math.max(0, minDays));
    }
}
