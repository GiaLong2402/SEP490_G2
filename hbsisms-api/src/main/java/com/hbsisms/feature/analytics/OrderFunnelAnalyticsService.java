package com.hbsisms.feature.analytics;

import com.hbsisms.common.exception.ApiException;
import com.hbsisms.feature.analytics.dto.OrderFunnelAnalyticsResponse;
import com.hbsisms.feature.analytics.dto.OrderFunnelStepResponse;
import com.hbsisms.feature.analytics.dto.OrderStatusBucketResponse;
import com.hbsisms.feature.sales.OrderEventRepository;
import com.hbsisms.feature.sales.OrderEventRepository.FunnelEventCountRow;
import com.hbsisms.feature.sales.OrderState;
import com.hbsisms.feature.sales.SalesOrderRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Status mix + lifecycle funnel (Inter 4 #5 — Duy). */
@Service
public class OrderFunnelAnalyticsService {

    static final String BUCKET_DRAFT_PENDING = "draft_pending";
    static final String BUCKET_IN_PROGRESS = "in_progress";
    static final String BUCKET_SUCCESS = "success";
    static final String BUCKET_CANCELLED = "cancelled";

    private static final List<String> FUNNEL_STEPS = List.of(
            "created", "confirmed", "preparing", "to_ship", "delivered", "completed");

    private final SalesOrderRepository salesOrderRepository;
    private final OrderEventRepository orderEventRepository;

    public OrderFunnelAnalyticsService(
            SalesOrderRepository salesOrderRepository, OrderEventRepository orderEventRepository) {
        this.salesOrderRepository = salesOrderRepository;
        this.orderEventRepository = orderEventRepository;
    }

    @Transactional(readOnly = true)
    public OrderFunnelAnalyticsResponse funnel(LocalDate fromDate, LocalDate toDate) {
        requireRange(fromDate, toDate);
        Instant from = AnalyticsDateSupport.startInclusive(fromDate);
        Instant toExclusive = AnalyticsDateSupport.endExclusive(toDate);

        Map<OrderState, Long> byState = new EnumMap<>(OrderState.class);
        for (Object[] row : salesOrderRepository.countByStateInPlacedRange(from, toExclusive)) {
            OrderState state = (OrderState) row[0];
            long count = ((Number) row[1]).longValue();
            byState.put(state, count);
        }

        long draftPending = byState.getOrDefault(OrderState.PENDING, 0L);
        long inProgress = sumStates(
                byState,
                OrderState.CONFIRMED,
                OrderState.AWAITING_DEPOSIT,
                OrderState.IN_PRODUCTION,
                OrderState.AWAITING_SETTLEMENT,
                OrderState.PREPARING,
                OrderState.TO_SHIP,
                OrderState.PARTIAL,
                OrderState.DELIVERED);
        long success = byState.getOrDefault(OrderState.COMPLETED, 0L);
        long cancelled = sumStates(byState, OrderState.CANCELLED, OrderState.EXPIRED);
        long total = draftPending + inProgress + success + cancelled;

        List<OrderStatusBucketResponse> buckets = List.of(
                bucket(BUCKET_DRAFT_PENDING, draftPending, total),
                bucket(BUCKET_IN_PROGRESS, inProgress, total),
                bucket(BUCKET_SUCCESS, success, total),
                bucket(BUCKET_CANCELLED, cancelled, total));

        Map<String, Long> reached = new HashMap<>();
        for (FunnelEventCountRow row :
                orderEventRepository.countFunnelReachedByEventType(from, toExclusive)) {
            String type = row.getEventType();
            long count = row.getReachedCount();
            if ("completed_counter".equals(type)) {
                reached.merge("completed", count, Long::sum);
            } else {
                reached.merge(type, count, Long::sum);
            }
        }

        List<OrderFunnelStepResponse> steps = new ArrayList<>(FUNNEL_STEPS.size());
        Long previous = null;
        for (String step : FUNNEL_STEPS) {
            long count = reached.getOrDefault(step, 0L);
            // First step: vs total placed; later steps: vs previous step reached.
            BigDecimal conversion = previous == null
                    ? AnalyticsRates.ratePct(count, total)
                    : AnalyticsRates.ratePct(count, previous);
            steps.add(new OrderFunnelStepResponse(step, count, conversion));
            previous = count;
        }

        return new OrderFunnelAnalyticsResponse(
                fromDate,
                toDate,
                total,
                AnalyticsRates.ratePct(success, total),
                AnalyticsRates.ratePct(cancelled, total),
                buckets,
                List.copyOf(steps));
    }

    static void requireRange(LocalDate fromDate, LocalDate toDate) {
        if (fromDate == null || toDate == null) {
            throw ApiException.badRequest("fromDate và toDate là bắt buộc");
        }
        if (fromDate.isAfter(toDate)) {
            throw ApiException.badRequest("fromDate không được sau toDate");
        }
    }

    static String statusBucketOf(OrderState state) {
        if (state == null) {
            return BUCKET_DRAFT_PENDING;
        }
        return switch (state) {
            case PENDING -> BUCKET_DRAFT_PENDING;
            case CONFIRMED,
                    AWAITING_DEPOSIT,
                    IN_PRODUCTION,
                    AWAITING_SETTLEMENT,
                    PREPARING,
                    TO_SHIP,
                    PARTIAL,
                    DELIVERED -> BUCKET_IN_PROGRESS;
            case COMPLETED -> BUCKET_SUCCESS;
            case CANCELLED, EXPIRED -> BUCKET_CANCELLED;
        };
    }

    private static OrderStatusBucketResponse bucket(String name, long count, long total) {
        return new OrderStatusBucketResponse(name, count, AnalyticsRates.ratePct(count, total));
    }

    private static long sumStates(Map<OrderState, Long> byState, OrderState... states) {
        long sum = 0L;
        for (OrderState state : states) {
            sum += byState.getOrDefault(state, 0L);
        }
        return sum;
    }
}
