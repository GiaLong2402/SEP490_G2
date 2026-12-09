package com.hbsisms.feature.analytics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.hbsisms.common.exception.ApiException;
import com.hbsisms.feature.analytics.dto.OrderCancelAnalyticsResponse;
import com.hbsisms.feature.sales.OrderEventRepository;
import com.hbsisms.feature.sales.OrderEventRepository.CancelEventRow;
import com.hbsisms.feature.sales.SalesOrderRepository;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class OrderCancelAnalyticsServiceTest {

    @Mock
    private SalesOrderRepository salesOrderRepository;
    @Mock
    private OrderEventRepository orderEventRepository;

    private OrderCancelAnalyticsService service;

    @BeforeEach
    void setUp() {
        service = new OrderCancelAnalyticsService(salesOrderRepository, orderEventRepository);
    }

    @Test
    void cancellations_rejectsInvertedRange() {
        assertThatThrownBy(
                        () -> service.cancellations(LocalDate.of(2026, 2, 1), LocalDate.of(2026, 1, 1)))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("fromDate");
    }

    @Test
    void cancellations_empty_nullAverages() {
        when(orderEventRepository.findLatestCancelEventsInPlacedRange(any(), any()))
                .thenReturn(List.of());
        when(salesOrderRepository.averageCompleteHours(any(), any())).thenReturn(null);
        when(salesOrderRepository.averageCancelHours(any(), any())).thenReturn(null);

        OrderCancelAnalyticsResponse res =
                service.cancellations(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 31));

        assertThat(res.totalCancelled()).isZero();
        assertThat(res.reasons()).isEmpty();
        assertThat(res.avgCompleteHours()).isNull();
        assertThat(res.avgCancelHours()).isNull();
    }

    @Test
    void cancellations_groupsReasonsAndRoundsHours() {
        when(orderEventRepository.findLatestCancelEventsInPlacedRange(any(), any()))
                .thenReturn(List.of(
                        cancelRow("cancelled", "Hủy đơn: Khách đổi ý"),
                        cancelRow("cancelled", "Hủy đơn: khách đổi ý"),
                        cancelRow("cancelled", "Hủy đơn (đã thu tiền — chờ hoàn tiền): Sai địa chỉ"),
                        cancelRow("expired", "Hết hạn giữ hàng"),
                        cancelRow("cancelled", "Hủy đơn: "),
                        cancelRow("cancelled", null)));
        when(salesOrderRepository.averageCompleteHours(any(), any())).thenReturn(12.345);
        when(salesOrderRepository.averageCancelHours(any(), any())).thenReturn(3.0);

        OrderCancelAnalyticsResponse res =
                service.cancellations(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 31));

        assertThat(res.totalCancelled()).isEqualTo(6);
        assertThat(res.avgCompleteHours()).isEqualByComparingTo("12.35");
        assertThat(res.avgCancelHours()).isEqualByComparingTo("3.00");

        assertThat(res.reasons()).extracting(r -> r.reason())
                .containsExactly("khách đổi ý", "unspecified", "expired_hold", "sai địa chỉ");
        assertThat(res.reasons().get(0).count()).isEqualTo(2);
        assertThat(res.reasons().get(0).ratePct()).isEqualByComparingTo(
                AnalyticsRates.ratePct(2, 6));
        assertThat(res.reasons().stream()
                        .filter(r -> "unspecified".equals(r.reason()))
                        .findFirst()
                        .orElseThrow()
                        .count())
                .isEqualTo(2);
    }

    @Test
    void normalizeReason_variants() {
        assertThat(OrderCancelAnalyticsService.normalizeReason("expired", "anything"))
                .isEqualTo("expired_hold");
        assertThat(OrderCancelAnalyticsService.normalizeReason("cancelled", "Hủy đơn: Hết hàng"))
                .isEqualTo("hết hàng");
        assertThat(OrderCancelAnalyticsService.normalizeReason(
                        "cancelled", "Hủy đơn (đã thu tiền — chờ hoàn tiền): Lệch tiền"))
                .isEqualTo("lệch tiền");
        assertThat(OrderCancelAnalyticsService.normalizeReason("cancelled", "Hủy đơn:"))
                .isEqualTo("unspecified");
        assertThat(OrderCancelAnalyticsService.normalizeReason("cancelled", "  "))
                .isEqualTo("unspecified");
    }

    @Test
    void hoursOrNull_handlesNaN() {
        assertThat(AnalyticsRates.hoursOrNull(null)).isNull();
        assertThat(AnalyticsRates.hoursOrNull(Double.NaN)).isNull();
        assertThat(AnalyticsRates.hoursOrNull(1.234)).isEqualByComparingTo("1.23");
    }

    private static CancelEventRow cancelRow(String type, String description) {
        return new CancelEventRow() {
            @Override
            public String getEventType() {
                return type;
            }

            @Override
            public String getDescription() {
                return description;
            }
        };
    }
}
