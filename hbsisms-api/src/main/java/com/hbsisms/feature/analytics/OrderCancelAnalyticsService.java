package com.hbsisms.feature.analytics;

import com.hbsisms.feature.analytics.dto.CancelReasonShareResponse;
import com.hbsisms.feature.analytics.dto.OrderCancelAnalyticsResponse;
import com.hbsisms.feature.sales.OrderEventRepository;
import com.hbsisms.feature.sales.OrderEventRepository.CancelEventRow;
import com.hbsisms.feature.sales.SalesOrderRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Cancel-reason mix + avg complete/cancel hours  */
@Service
public class OrderCancelAnalyticsService {

    static final String REASON_EXPIRED_HOLD = "expired_hold";
    static final String REASON_UNSPECIFIED = "unspecified";

    private static final String PREFIX_CANCEL = "Hủy đơn:";
    private static final String PREFIX_CANCEL_PAID = "Hủy đơn (đã thu tiền — chờ hoàn tiền):";

    private final SalesOrderRepository salesOrderRepository;
    private final OrderEventRepository orderEventRepository;

    public OrderCancelAnalyticsService(
            SalesOrderRepository salesOrderRepository, OrderEventRepository orderEventRepository) {
        this.salesOrderRepository = salesOrderRepository;
        this.orderEventRepository = orderEventRepository;
    }

    @Transactional(readOnly = true)
    public OrderCancelAnalyticsResponse cancellations(LocalDate fromDate, LocalDate toDate) {
        OrderFunnelAnalyticsService.requireRange(fromDate, toDate);
        Instant from = AnalyticsDateSupport.startInclusive(fromDate);
        Instant toExclusive = AnalyticsDateSupport.endExclusive(toDate);

        List<CancelEventRow> events =
                orderEventRepository.findLatestCancelEventsInPlacedRange(from, toExclusive);

        Map<String, Long> byReason = new LinkedHashMap<>();
        for (CancelEventRow row : events) {
            String reason = normalizeReason(row.getEventType(), row.getDescription());
            byReason.merge(reason, 1L, Long::sum);
        }

        long totalCancelled = events.size();
        List<CancelReasonShareResponse> reasons = new ArrayList<>(byReason.size());
        byReason.entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue(Comparator.reverseOrder())
                        .thenComparing(Map.Entry.comparingByKey()))
                .forEach(entry -> reasons.add(new CancelReasonShareResponse(
                        entry.getKey(),
                        entry.getValue(),
                        AnalyticsRates.ratePct(entry.getValue(), totalCancelled))));

        BigDecimal avgComplete =
                AnalyticsRates.hoursOrNull(salesOrderRepository.averageCompleteHours(from, toExclusive));
        BigDecimal avgCancel =
                AnalyticsRates.hoursOrNull(salesOrderRepository.averageCancelHours(from, toExclusive));

        return new OrderCancelAnalyticsResponse(
                fromDate,
                toDate,
                totalCancelled,
                List.copyOf(reasons),
                avgComplete,
                avgCancel);
    }

    /** Normalize free-text cancel description / expire event into a stable reason key. */
    static String normalizeReason(String eventType, String description) {
        if (eventType != null && "expired".equalsIgnoreCase(eventType.trim())) {
            return REASON_EXPIRED_HOLD;
        }
        String text = description == null ? "" : description.trim();
        if (text.isEmpty()) {
            return REASON_UNSPECIFIED;
        }
        if (startsIgnoreCase(text, PREFIX_CANCEL_PAID)) {
            text = text.substring(PREFIX_CANCEL_PAID.length()).trim();
        } else if (startsIgnoreCase(text, PREFIX_CANCEL)) {
            text = text.substring(PREFIX_CANCEL.length()).trim();
        }
        if (text.isEmpty()) {
            return REASON_UNSPECIFIED;
        }
        return text.toLowerCase(Locale.ROOT);
    }

    private static boolean startsIgnoreCase(String value, String prefix) {
        return value.regionMatches(true, 0, prefix, 0, prefix.length());
    }
}
