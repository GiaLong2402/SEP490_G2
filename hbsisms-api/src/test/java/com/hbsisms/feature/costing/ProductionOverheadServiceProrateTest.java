package com.hbsisms.feature.costing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class ProductionOverheadServiceProrateTest {

    @Mock
    private ProductionOverheadMonthRepository monthRepository;
    @Mock
    private CostPeriodRepository periodRepository;

    private ProductionOverheadService service;

    @BeforeEach
    void setUp() {
        service = new ProductionOverheadService(monthRepository, periodRepository);
    }

    @Test
    void billingLabelFor_before25_isCurrentMonth() {
        assertThat(ProductionOverheadService.billingLabelFor(LocalDate.of(2026, 11, 24)))
                .isEqualTo(YearMonth.of(2026, 11));
    }

    @Test
    void billingLabelFor_onOrAfter25_isNextMonth() {
        assertThat(ProductionOverheadService.billingLabelFor(LocalDate.of(2026, 10, 25)))
                .isEqualTo(YearMonth.of(2026, 11));
        assertThat(ProductionOverheadService.billingLabelFor(LocalDate.of(2026, 11, 25)))
                .isEqualTo(YearMonth.of(2026, 12));
    }

    @Test
    void cycle_november_isOct25ToNov25() {
        YearMonth nov = YearMonth.of(2026, 11);
        assertThat(ProductionOverheadService.cycleStart(nov)).isEqualTo(LocalDate.of(2026, 10, 25));
        assertThat(ProductionOverheadService.cycleEndExclusive(nov)).isEqualTo(LocalDate.of(2026, 11, 25));
        assertThat(ProductionOverheadService.cycleLengthDays(nov)).isEqualTo(31);
    }

    @Test
    void prorateTotal_fullBillingCycle_takesEntireMonthAmount() {
        ProductionOverheadMonth nov = month("2026-11", "3100000");
        when(monthRepository.findWithLinesBetween(anyString(), anyString())).thenReturn(List.of(nov));

        BigDecimal total = service.prorateTotal(LocalDate.of(2026, 10, 25), LocalDate.of(2026, 11, 24));
        assertThat(total).isEqualByComparingTo("3100000.00");
    }

    @Test
    void prorateTotal_halfCycle_usesDayShare() {
        ProductionOverheadMonth nov = month("2026-11", "3100000");
        when(monthRepository.findWithLinesBetween(anyString(), anyString())).thenReturn(List.of(nov));

        // 25/10–9/11 = 16 ngày / 31
        BigDecimal total = service.prorateTotal(LocalDate.of(2026, 10, 25), LocalDate.of(2026, 11, 9));
        assertThat(total).isEqualByComparingTo("1600000.00");
    }

    @Test
    void normalizeYearMonth_acceptsValid() {
        assertThat(ProductionOverheadService.normalizeYearMonth("2026-03")).isEqualTo("2026-03");
    }

    private static ProductionOverheadMonth month(String ym, String amount) {
        ProductionOverheadMonth m = new ProductionOverheadMonth();
        m.setYearMonth(ym);
        ProductionOverheadLine line = new ProductionOverheadLine();
        line.setCategory(ProductionOverheadCategory.ELECTRICITY);
        line.setAmount(new BigDecimal(amount));
        m.replaceLines(List.of(line));
        return m;
    }
}
