package com.hbsisms.feature.analytics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.hbsisms.common.exception.ApiException;
import com.hbsisms.feature.analytics.dto.OrderFunnelAnalyticsResponse;
import com.hbsisms.feature.sales.OrderEventRepository;
import com.hbsisms.feature.sales.OrderEventRepository.FunnelEventCountRow;
import com.hbsisms.feature.sales.OrderState;
import com.hbsisms.feature.sales.SalesOrderRepository;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class OrderFunnelAnalyticsServiceTest {

    @Mock
    private SalesOrderRepository salesOrderRepository;
    @Mock
    private OrderEventRepository orderEventRepository;

    private OrderFunnelAnalyticsService service;

    @BeforeEach
    void setUp() {
        service = new OrderFunnelAnalyticsService(salesOrderRepository, orderEventRepository);
    }

    @Test
    void funnel_rejectsInvertedRange() {
        assertThatThrownBy(() -> service.funnel(LocalDate.of(2026, 2, 1), LocalDate.of(2026, 1, 1)))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("fromDate");
    }

    @Test
    void funnel_emptyRange_zeros() {
        when(salesOrderRepository.countByStateInPlacedRange(any(), any())).thenReturn(List.of());
        when(orderEventRepository.countFunnelReachedByEventType(any(), any())).thenReturn(List.of());

        OrderFunnelAnalyticsResponse res =
                service.funnel(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 31));

        assertThat(res.totalOrders()).isZero();
        assertThat(res.successRate()).isEqualByComparingTo("0.00");
        assertThat(res.cancelRate()).isEqualByComparingTo("0.00");
        assertThat(res.statusBuckets()).hasSize(4);
        assertThat(res.statusBuckets()).allMatch(b -> b.count() == 0L);
        assertThat(res.funnelSteps()).hasSize(6);
        assertThat(res.funnelSteps()).allMatch(s -> s.reachedCount() == 0L);
    }

    @Test
    void funnel_mapsBucketsRatesAndMergesCompletedCounter() {
        when(salesOrderRepository.countByStateInPlacedRange(any(), any()))
                .thenReturn(List.of(
                        new Object[] {OrderState.PENDING, 2L},
                        new Object[] {OrderState.CONFIRMED, 1L},
                        new Object[] {OrderState.PREPARING, 1L},
                        new Object[] {OrderState.COMPLETED, 4L},
                        new Object[] {OrderState.CANCELLED, 1L},
                        new Object[] {OrderState.EXPIRED, 1L}));
        when(orderEventRepository.countFunnelReachedByEventType(any(), any()))
                .thenReturn(List.of(
                        funnelRow("created", 10),
                        funnelRow("confirmed", 8),
                        funnelRow("completed", 3),
                        funnelRow("completed_counter", 1)));

        OrderFunnelAnalyticsResponse res =
                service.funnel(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 31));

        // 2+1+1+4+1+1 = 10
        assertThat(res.totalOrders()).isEqualTo(10);
        assertThat(res.successRate()).isEqualByComparingTo("40.00");
        assertThat(res.cancelRate()).isEqualByComparingTo("20.00");

        assertThat(res.statusBuckets().get(0).bucket()).isEqualTo("draft_pending");
        assertThat(res.statusBuckets().get(0).count()).isEqualTo(2);
        assertThat(res.statusBuckets().get(1).bucket()).isEqualTo("in_progress");
        assertThat(res.statusBuckets().get(1).count()).isEqualTo(2);
        assertThat(res.statusBuckets().get(2).bucket()).isEqualTo("success");
        assertThat(res.statusBuckets().get(2).count()).isEqualTo(4);
        assertThat(res.statusBuckets().get(3).bucket()).isEqualTo("cancelled");
        assertThat(res.statusBuckets().get(3).count()).isEqualTo(2);

        assertThat(res.funnelSteps().get(0).step()).isEqualTo("created");
        assertThat(res.funnelSteps().get(0).reachedCount()).isEqualTo(10);
        assertThat(res.funnelSteps().get(0).conversionFromPreviousPct())
                .isEqualByComparingTo("100.00");
        assertThat(res.funnelSteps().get(1).step()).isEqualTo("confirmed");
        assertThat(res.funnelSteps().get(1).conversionFromPreviousPct())
                .isEqualByComparingTo("80.00");
        assertThat(res.funnelSteps().get(5).step()).isEqualTo("completed");
        assertThat(res.funnelSteps().get(5).reachedCount()).isEqualTo(4);
    }

    @Test
    void statusBucketOf_mapsStates() {
        assertThat(OrderFunnelAnalyticsService.statusBucketOf(OrderState.PENDING))
                .isEqualTo("draft_pending");
        assertThat(OrderFunnelAnalyticsService.statusBucketOf(OrderState.PARTIAL))
                .isEqualTo("in_progress");
        assertThat(OrderFunnelAnalyticsService.statusBucketOf(OrderState.COMPLETED))
                .isEqualTo("success");
        assertThat(OrderFunnelAnalyticsService.statusBucketOf(OrderState.EXPIRED))
                .isEqualTo("cancelled");
    }

    @Test
    void ratePct_zeroTotal() {
        assertThat(AnalyticsRates.ratePct(5, 0)).isEqualByComparingTo("0.00");
        assertThat(AnalyticsRates.ratePct(1, 4)).isEqualByComparingTo("25.00");
    }

    private static FunnelEventCountRow funnelRow(String type, long count) {
        return new FunnelEventCountRow() {
            @Override
            public String getEventType() {
                return type;
            }

            @Override
            public long getReachedCount() {
                return count;
            }
        };
    }
}
