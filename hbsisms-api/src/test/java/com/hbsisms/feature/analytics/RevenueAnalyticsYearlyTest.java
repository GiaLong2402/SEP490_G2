package com.hbsisms.feature.analytics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.hbsisms.common.exception.ApiException;
import com.hbsisms.feature.analytics.dto.YearlyRevenueResponse;
import com.hbsisms.feature.costing.CostPeriodRepository;
import com.hbsisms.feature.costing.ProductionOverheadService;
import com.hbsisms.feature.sales.DeliveryRepository;
import com.hbsisms.feature.sales.SalesOrderRepository;
import com.hbsisms.feature.sales.SalesOrderRepository.RevenueBucketRow;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class RevenueAnalyticsYearlyTest {

    private final SalesOrderRepository salesOrderRepository = mock(SalesOrderRepository.class);
    private final ProductionOverheadService overhead = mock(ProductionOverheadService.class);
    private final DeliveryRepository deliveryRepository = mock(DeliveryRepository.class);
    private final RevenueAnalyticsService service = new RevenueAnalyticsService(
            salesOrderRepository, overhead, mock(CostPeriodRepository.class), deliveryRepository);

    private static RevenueBucketRow day(LocalDate d, String revenue, String cogs, long orders, String retained) {
        Instant start = d.atStartOfDay(AnalyticsDateSupport.VN).toInstant();
        RevenueBucketRow row = mock(RevenueBucketRow.class);
        when(row.getBucketStart()).thenReturn(start);
        when(row.getRevenue()).thenReturn(new BigDecimal(revenue));
        when(row.getCogs()).thenReturn(new BigDecimal(cogs));
        when(row.getOrderCount()).thenReturn(orders);
        when(row.getVoidRetained()).thenReturn(new BigDecimal(retained));
        return row;
    }

    @Test
    void yearly_putsDaysIntoBillingCycleMonthsAndComparesWithPreviousYear() {
        // 2024: 24/01 thuộc tháng 1; 25/01 thuộc tháng 2.  2023: 10/03 thuộc tháng 3.
        List<RevenueBucketRow> y2024 = List.of(
                day(LocalDate.of(2024, 1, 24), "100000", "40000", 1, "0"),
                day(LocalDate.of(2024, 1, 25), "200000", "50000", 2, "30000"));
        List<RevenueBucketRow> y2023 = List.of(day(LocalDate.of(2023, 3, 10), "80000", "30000", 1, "0"));
        when(salesOrderRepository.aggregateCompletedRevenue(any(), any(), eq("day")))
                .thenReturn(y2024)
                .thenReturn(y2023);
        when(overhead.prorateByBucket(any(), any(), any())).thenReturn(Map.of());
        when(deliveryRepository.sumActualCostDeliveredBetween(any(), any())).thenReturn(BigDecimal.ZERO);

        YearlyRevenueResponse res = service.yearly(2024);

        assertThat(res.months()).hasSize(12);
        assertThat(res.previousMonths()).hasSize(12);
        assertThat(res.fromDate()).isEqualTo(LocalDate.of(2023, 12, 25));
        assertThat(res.toDate()).isEqualTo(LocalDate.of(2024, 12, 24));
        assertThat(res.months().get(0).revenue()).isEqualByComparingTo("100000");
        assertThat(res.months().get(0).fromDate()).isEqualTo(LocalDate.of(2023, 12, 25));
        assertThat(res.months().get(1).revenue()).isEqualByComparingTo("200000");
        assertThat(res.months().get(1).retainedFromVoided()).isEqualByComparingTo("30000");
        assertThat(res.months().get(1).profit()).isEqualByComparingTo("150000");
        assertThat(res.previousMonths().get(2).revenue()).isEqualByComparingTo("80000");
        assertThat(res.months().stream().noneMatch(YearlyRevenueResponse.MonthPoint::future)).isTrue();
        assertThat(res.total().revenue()).isEqualByComparingTo("300000");
        assertThat(res.previousTotal().revenue()).isEqualByComparingTo("80000");
        assertThat(res.revenueGrowthPct()).isEqualByComparingTo("275.00");
    }

    @Test
    void yearly_rejectsInvalidYear() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.yearly(1500))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void yearly_marksFutureMonthsAndComparesOnlyElapsedMonths() {
        int year = LocalDate.now(AnalyticsDateSupport.VN).getYear() + 1;
        when(salesOrderRepository.aggregateCompletedRevenue(any(), any(), eq("day"))).thenReturn(List.of());
        when(overhead.prorateByBucket(any(), any(), any())).thenReturn(Map.of());
        when(deliveryRepository.sumActualCostDeliveredBetween(any(), any())).thenReturn(BigDecimal.ZERO);

        YearlyRevenueResponse res = service.yearly(year);

        // Năm sau: chỉ tháng 1 có thể đã bắt đầu (25/12) — nhiều nhất 1 tháng "đã qua".
        assertThat(res.elapsedMonths()).isLessThanOrEqualTo(1);
        assertThat(res.months().get(11).future()).isTrue();
        assertThat(res.revenueGrowthPct()).isNull();
    }
}
