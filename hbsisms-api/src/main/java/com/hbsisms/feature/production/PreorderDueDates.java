package com.hbsisms.feature.production;

import com.hbsisms.feature.sales.Quote;
import com.hbsisms.feature.sales.SalesOrder;
import com.hbsisms.feature.sales.SalesRequest;
import java.time.LocalDate;

/** Ngày hẹn khách và ngày cần hoàn thành gợi ý cho lệnh SX từ đơn đặt trước. */
public final class PreorderDueDates {

    /** Làm xong trước ngày hẹn khách bao nhiêu ngày (giao tận nơi và nhà xe như nhau). */
    private static final int BUFFER_DAYS = 1;

    private PreorderDueDates() {}

    /** Ngày dự kiến giao trên yêu cầu khách (SalesRequest.expectedDate). */
    public static LocalDate promisedDate(SalesOrder salesOrder) {
        if (salesOrder == null) {
            return null;
        }
        Quote quote = salesOrder.getSourceQuote();
        if (quote == null) {
            return null;
        }
        SalesRequest request = quote.getRequest();
        return request == null ? null : request.getExpectedDate();
    }

    /**
     * Ngày hẹn khách trừ 1 ngày, không sớm hơn hôm nay.
     * Null khi chưa có ngày hẹn hoặc đã quá hẹn (người duyệt tự chọn).
     */
    public static LocalDate suggest(LocalDate promised, LocalDate today) {
        if (promised == null || promised.isBefore(today)) {
            return null;
        }
        LocalDate due = promised.minusDays(BUFFER_DAYS);
        return due.isBefore(today) ? today : due;
    }
}
