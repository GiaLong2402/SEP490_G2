package com.hbsisms.feature.costing;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class CostItemBalanceOutboundTest {

    @Test
    void applyOutbound_highUnitCost_doesNotMakeClosingValueNegative() {
        CostPeriod period = new CostPeriod();
        period.setStatus(CostPeriodStatus.OPEN);
        CostItemBalance row = CostItemBalance.opening(
                period, CostItemType.RAW_MATERIAL, 3L, new BigDecimal("10"), new BigDecimal("200000"));
        row.applyInbound(new BigDecimal("5"), new BigDecimal("300000"));

        // WAC liên hoàn cao hơn ĐG sổ kỳ → trước đây closing_value âm → chk_cost_bal_nonneg.
        row.applyOutbound(new BigDecimal("13.557"), new BigDecimal("33333.33"));

        assertThat(row.getClosingQty().signum()).isGreaterThanOrEqualTo(0);
        assertThat(row.getClosingValue().signum()).isGreaterThanOrEqualTo(0);
        assertThat(row.getOutboundQty().signum()).isGreaterThanOrEqualTo(0);
        assertThat(row.getOutboundValue().signum()).isGreaterThanOrEqualTo(0);
    }
}
