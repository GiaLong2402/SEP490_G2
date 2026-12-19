package com.hbsisms.feature.analytics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

import com.hbsisms.common.exception.ApiException;
import com.hbsisms.feature.analytics.dto.RevenueAnalyticsResponse;
import com.hbsisms.feature.costing.CostPeriod;
import com.hbsisms.feature.costing.CostPeriodRepository;
import com.hbsisms.feature.costing.CostPeriodStatus;
import com.hbsisms.feature.costing.ProductionOverheadService;
import com.hbsisms.feature.sales.DeliveryRepository;
import com.hbsisms.feature.sales.SalesOrderRepository;
import com.hbsisms.feature.sales.SalesOrderRepository.RevenueBucketRow;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class RevenueAnalyticsServiceTest {

    @Mock
    private SalesOrderRepository salesOrderRepository;

    @Mock
    private ProductionOverheadService productionOverheadService;

    @Mock
    private CostPeriodRepository costPeriodRepository;

    @Mock
    private DeliveryRepository deliveryRepository;

    private RevenueAnalyticsService service;

    @BeforeEach
    void setUp() {
        service = new RevenueAnalyticsService(
                salesOrderRepository, productionOverheadService, costPeriodRepository, deliveryRepository);
        lenient().when(costPeriodRepository.findByPeriodStartBetween(any(), any())).thenReturn(List.of());
        lenient()
                .when(deliveryRepository.sumActualCostDeliveredBetween(any(), any()))
                .thenReturn(BigDecimal.ZERO);
    }

    @Test
    void marginPct_zeroRevenue_returnsZero() {
        assertThat(RevenueAnalyticsService.marginPct(BigDecimal.ZERO, BigDecimal.TEN))
                .isEqualByComparingTo("0.00");
    }

    @Test
    void marginPct_computesPercent() {
        assertThat(RevenueAnalyticsService.marginPct(new BigDecimal("200"), new BigDecimal("50")))
                .isEqualByComparingTo("25.00");
    }

    @Test
    void growthPct_previousZero_returnsNull() {
        assertThat(RevenueAnalyticsService.growthPct(new BigDecimal("100"), BigDecimal.ZERO)).isNull();
        assertThat(RevenueAnalyticsService.growthPct(5L, 0L)).isNull();
    }

    @Test
    void growthPct_computesSignedPercent() {
        assertThat(RevenueAnalyticsService.growthPct(new BigDecimal("150"), new BigDecimal("100")))
                .isEqualByComparingTo("50.00");
        assertThat(RevenueAnalyticsService.growthPct(new BigDecimal("80"), new BigDecimal("100")))
                .isEqualByComparingTo("-20.00");
        assertThat(RevenueAnalyticsService.growthPct(12L, 10L)).isEqualByComparingTo("20.00");
    }

    @Test
    void formatPeriod_dayMonthYear() {
        Instant bucket = LocalDate.of(2026, 3, 15)
                .atStartOfDay(AnalyticsDateSupport.VN)
                .toInstant();
        assertThat(RevenueAnalyticsService.formatPeriod(bucket, AnalyticsGroupBy.DAY))
                .isEqualTo("2026-03-15");
        assertThat(RevenueAnalyticsService.formatPeriod(bucket, AnalyticsGroupBy.MONTH))
                .isEqualTo("2026-03");
        assertThat(RevenueAnalyticsService.formatPeriod(bucket, AnalyticsGroupBy.YEAR))
                .isEqualTo("2026");
    }

    @Test
    void revenue_rejectsInvertedRange() {
        assertThatThrownBy(() -> service.revenue(
                        LocalDate.of(2026, 2, 1), LocalDate.of(2026, 1, 1), AnalyticsGroupBy.DAY))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("fromDate");
    }

    @Test
    void revenue_mapsBucketsAndTotals_withGrowthNullWhenPreviousEmpty() {
        Instant day = LocalDate.of(2026, 1, 10).atStartOfDay(AnalyticsDateSupport.VN).toInstant();
        when(salesOrderRepository.aggregateCompletedRevenue(any(), any(), eq("day")))
                .thenReturn(List.of(bucket(day, "100000", "40000", 2)))
                .thenReturn(List.of());
        when(productionOverheadService.prorateByBucket(any(), any(), any())).thenReturn(Map.of());
        when(productionOverheadService.prorateTotal(any(), any())).thenReturn(BigDecimal.ZERO);

        RevenueAnalyticsResponse res = service.revenue(
                LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 31), AnalyticsGroupBy.DAY);

        assertThat(res.revenue()).isEqualByComparingTo("100000");
        assertThat(res.cogs()).isEqualByComparingTo("40000");
        assertThat(res.profit()).isEqualByComparingTo("60000");
        assertThat(res.marginPct()).isEqualByComparingTo("60.00");
        assertThat(res.orderCount()).isEqualTo(2);
        assertThat(res.series()).hasSize(31);
        assertThat(res.series().get(0).period()).isEqualTo("2026-01-01");
        assertThat(res.series().get(9).period()).isEqualTo("2026-01-10");
        assertThat(res.series().get(9).revenue()).isEqualByComparingTo("100000");
        assertThat(res.series().get(30).period()).isEqualTo("2026-01-31");
        assertThat(res.overhead()).isEqualByComparingTo("0");
        assertThat(res.netProfit()).isEqualByComparingTo("60000");
        assertThat(res.overheadEmbeddedInCogs()).isFalse();
        assertThat(res.previousFrom()).isEqualTo(LocalDate.of(2025, 12, 1));
        assertThat(res.previousTo()).isEqualTo(LocalDate.of(2025, 12, 31));
        assertThat(res.previousRevenue()).isEqualByComparingTo("0");
        assertThat(res.previousOrderCount()).isZero();
        assertThat(res.revenueGrowthPct()).isNull();
        assertThat(res.profitGrowthPct()).isNull();
        assertThat(res.orderCountGrowthPct()).isNull();
        assertThat(res.netProfitGrowthPct()).isNull();
    }

    @Test
    void revenue_openPeriod_subtractsProratedOverheadFromNetProfit() {
        Instant day = LocalDate.of(2026, 1, 10).atStartOfDay(AnalyticsDateSupport.VN).toInstant();
        when(salesOrderRepository.aggregateCompletedRevenue(any(), any(), eq("day")))
                .thenReturn(List.of(bucket(day, "100000", "40000", 2)))
                .thenReturn(List.of());
        when(productionOverheadService.prorateByBucket(any(), any(), any()))
                .thenReturn(Map.of("2026-01-10", new BigDecimal("3100.00")))
                .thenReturn(Map.of());
        when(productionOverheadService.prorateTotal(any(), any()))
                .thenReturn(new BigDecimal("3100.00"))
                .thenReturn(BigDecimal.ZERO);

        RevenueAnalyticsResponse res = service.revenue(
                LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 31), AnalyticsGroupBy.DAY);

        assertThat(res.profit()).isEqualByComparingTo("60000");
        assertThat(res.overhead()).isEqualByComparingTo("3100.00");
        assertThat(res.netProfit()).isEqualByComparingTo("56900.00");
        assertThat(res.overheadEmbeddedInCogs()).isFalse();
        var dayPoint = res.series().stream()
                .filter(p -> p.period().equals("2026-01-10"))
                .findFirst()
                .orElseThrow();
        assertThat(dayPoint.overhead()).isEqualByComparingTo("3100.00");
        assertThat(dayPoint.netProfit()).isEqualByComparingTo("56900.00");
    }

    @Test
    void revenue_closedPeriod_stillSubtractsOverheadFromNet() {
        Instant day = LocalDate.of(2026, 1, 10).atStartOfDay(AnalyticsDateSupport.VN).toInstant();
        when(salesOrderRepository.aggregateCompletedRevenue(any(), any(), eq("day")))
                .thenReturn(List.of(bucket(day, "100000", "45000", 2)))
                .thenReturn(List.of());
        when(productionOverheadService.prorateByBucket(any(), any(), any()))
                .thenReturn(Map.of("2026-01-10", new BigDecimal("3100.00")))
                .thenReturn(Map.of());
        when(productionOverheadService.prorateTotal(any(), any()))
                .thenReturn(new BigDecimal("3100.00"))
                .thenReturn(BigDecimal.ZERO);

        RevenueAnalyticsResponse res = service.revenue(
                LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 31), AnalyticsGroupBy.DAY);

        assertThat(res.profit()).isEqualByComparingTo("55000");
        assertThat(res.overhead()).isEqualByComparingTo("3100.00");
        assertThat(res.netProfit()).isEqualByComparingTo("51900.00");
        assertThat(res.overheadEmbeddedInCogs()).isFalse();
        var dayPoint = res.series().stream()
                .filter(p -> p.period().equals("2026-01-10"))
                .findFirst()
                .orElseThrow();
        assertThat(dayPoint.netProfit()).isEqualByComparingTo("51900.00");
    }

    @Test
    void costMonthsRequiredClosed_billingCycle_usesLabelMonthOnly() {
        assertThat(RevenueAnalyticsService.costMonthsRequiredClosed(
                        LocalDate.of(2026, 10, 25), LocalDate.of(2026, 11, 24)))
                .containsExactly(java.time.YearMonth.of(2026, 11));
    }

    @Test
    void revenue_billingCycle_closedLabelMonth_stillSubtractsOverhead() {
        Instant day = LocalDate.of(2026, 11, 10).atStartOfDay(AnalyticsDateSupport.VN).toInstant();
        when(salesOrderRepository.aggregateCompletedRevenue(any(), any(), eq("day")))
                .thenReturn(List.of(bucket(day, "100000", "45000", 2)))
                .thenReturn(List.of());
        when(productionOverheadService.prorateByBucket(any(), any(), any()))
                .thenReturn(Map.of("2026-11-10", new BigDecimal("3100.00")))
                .thenReturn(Map.of());
        when(productionOverheadService.prorateTotal(any(), any()))
                .thenReturn(new BigDecimal("3100.00"))
                .thenReturn(BigDecimal.ZERO);

        RevenueAnalyticsResponse res = service.revenue(
                LocalDate.of(2026, 10, 25), LocalDate.of(2026, 11, 24), AnalyticsGroupBy.DAY);

        assertThat(res.overheadEmbeddedInCogs()).isFalse();
        assertThat(res.netProfit()).isEqualByComparingTo(res.profit().subtract(res.overhead()));
    }

    @Test
    void enumeratePeriods_day_isContiguousAndSorted() {
        assertThat(RevenueAnalyticsService.enumeratePeriods(
                        LocalDate.of(2026, 1, 30), LocalDate.of(2026, 2, 2), AnalyticsGroupBy.DAY))
                .containsExactly("2026-01-30", "2026-01-31", "2026-02-01", "2026-02-02");
    }

    @Test
    void previousComparableRange_fullMonth_usesPreviousCalendarMonth() {
        LocalDate[] prev = RevenueAnalyticsService.previousComparableRange(
                LocalDate.of(2026, 3, 1), LocalDate.of(2026, 3, 31));
        assertThat(prev[0]).isEqualTo(LocalDate.of(2026, 2, 1));
        assertThat(prev[1]).isEqualTo(LocalDate.of(2026, 2, 28));
    }

    @Test
    void previousComparableRange_fullBillingCycle_usesPreviousCycle() {
        LocalDate[] prev = RevenueAnalyticsService.previousComparableRange(
                LocalDate.of(2026, 10, 25), LocalDate.of(2026, 11, 24));
        assertThat(prev[0]).isEqualTo(LocalDate.of(2026, 9, 25));
        assertThat(prev[1]).isEqualTo(LocalDate.of(2026, 10, 24));
    }

    @Test
    void previousComparableRange_fullQuarter_usesPreviousQuarter() {
        LocalDate[] prev = RevenueAnalyticsService.previousComparableRange(
                LocalDate.of(2026, 4, 1), LocalDate.of(2026, 6, 30));
        assertThat(prev[0]).isEqualTo(LocalDate.of(2026, 1, 1));
        assertThat(prev[1]).isEqualTo(LocalDate.of(2026, 3, 31));
    }

    @Test
    void revenue_computesGrowthAgainstPreviousPeriod() {
        Instant cur = LocalDate.of(2026, 1, 20).atStartOfDay(AnalyticsDateSupport.VN).toInstant();
        Instant prev = LocalDate.of(2026, 1, 5).atStartOfDay(AnalyticsDateSupport.VN).toInstant();
        when(salesOrderRepository.aggregateCompletedRevenue(any(), any(), eq("day")))
                .thenReturn(List.of(bucket(cur, "200", "50", 4)))
                .thenReturn(List.of(bucket(prev, "100", "40", 2)));
        when(productionOverheadService.prorateByBucket(any(), any(), any())).thenReturn(Map.of());
        when(productionOverheadService.prorateTotal(any(), any())).thenReturn(BigDecimal.ZERO);

        RevenueAnalyticsResponse res = service.revenue(
                LocalDate.of(2026, 1, 11), LocalDate.of(2026, 1, 20), AnalyticsGroupBy.DAY);

        assertThat(res.previousFrom()).isEqualTo(LocalDate.of(2026, 1, 1));
        assertThat(res.previousTo()).isEqualTo(LocalDate.of(2026, 1, 10));
        assertThat(res.revenueGrowthPct()).isEqualByComparingTo("100.00");
        assertThat(res.profitGrowthPct()).isEqualByComparingTo("150.00");
        assertThat(res.orderCountGrowthPct()).isEqualByComparingTo("100.00");
    }

    @Test
    void revenue_includesRetainedFromVoidedOrdersInRevenueAndProfit() {
        Instant day = LocalDate.of(2026, 1, 10).atStartOfDay(AnalyticsDateSupport.VN).toInstant();
        when(salesOrderRepository.aggregateCompletedRevenue(any(), any(), eq("day")))
                .thenReturn(List.of(bucket(day, "150000", "40000", 2, "50000")))
                .thenReturn(List.of());
        when(productionOverheadService.prorateByBucket(any(), any(), any())).thenReturn(Map.of());
        when(productionOverheadService.prorateTotal(any(), any())).thenReturn(BigDecimal.ZERO);

        RevenueAnalyticsResponse res = service.revenue(
                LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 31), AnalyticsGroupBy.DAY);

        assertThat(res.revenue()).isEqualByComparingTo("150000");
        assertThat(res.profit()).isEqualByComparingTo("110000");
        assertThat(res.retainedFromVoided()).isEqualByComparingTo("50000");
        assertThat(res.orderCount()).isEqualTo(2);
        assertThat(res.voidedBreakdown().forfeitCount()).isEqualTo(1);
        assertThat(res.voidedBreakdown().forfeitAmount()).isEqualByComparingTo("50000");
        assertThat(res.voidedBreakdown().collected()).isEqualByComparingTo("50000");
    }

    private static CostPeriod closedPeriod(LocalDate periodStart) {
        CostPeriod p = new CostPeriod();
        p.setPeriodStart(periodStart);
        p.setStatus(CostPeriodStatus.CLOSED);
        p.setOpenedAt(Instant.parse("2026-01-01T00:00:00Z"));
        return p;
    }

    private static RevenueBucketRow bucket(
            Instant start, String revenue, String cogs, long orderCount) {
        return bucket(start, revenue, cogs, orderCount, "0");
    }

    private static RevenueBucketRow bucket(
            Instant start, String revenue, String cogs, long orderCount, String voidRetained) {
        BigDecimal retained = new BigDecimal(voidRetained);
        return new RevenueBucketRow() {
            @Override
            public BigDecimal getVoidRetained() {
                return retained;
            }

            @Override
            public long getVoidForfeitCount() {
                return retained.signum() > 0 ? 1 : 0;
            }

            @Override
            public BigDecimal getVoidForfeitAmount() {
                return retained;
            }

            @Override
            public long getVoidPartialCount() {
                return 0;
            }

            @Override
            public BigDecimal getVoidPartialAmount() {
                return BigDecimal.ZERO;
            }

            @Override
            public long getVoidFullRefundCount() {
                return 0;
            }

            @Override
            public BigDecimal getVoidCollected() {
                return retained;
            }

            @Override
            public Instant getBucketStart() {
                return start;
            }

            @Override
            public BigDecimal getRevenue() {
                return new BigDecimal(revenue);
            }

            @Override
            public BigDecimal getCogs() {
                return new BigDecimal(cogs);
            }

            @Override
            public long getOrderCount() {
                return orderCount;
            }
        };
    }
}
