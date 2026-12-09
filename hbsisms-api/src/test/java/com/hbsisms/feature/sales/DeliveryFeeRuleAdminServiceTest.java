package com.hbsisms.feature.sales;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.hbsisms.feature.sales.dto.DeliveryFeeRuleInputRequest;
import com.hbsisms.feature.system.AppConfigService;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class DeliveryFeeRuleAdminServiceTest {

    @Mock
    private DeliveryFeeRuleRepository feeRuleRepository;
    @Mock
    private AppConfigService appConfigService;

    private DeliveryFeeRuleAdminService service;

    @BeforeEach
    void setUp() {
        service = new DeliveryFeeRuleAdminService(feeRuleRepository, appConfigService);
        when(appConfigService.busHandoffKm()).thenReturn(30);
        when(appConfigService.maxDeliveryKmOrNull()).thenReturn(150);
    }

    @Test
    void update_busTier_persistsConfiguredCarrierFee() {
        DeliveryFeeRule existing = busRule(bd("0"));
        when(feeRuleRepository.findById(4L)).thenReturn(Optional.of(existing));
        when(feeRuleRepository.save(any(DeliveryFeeRule.class))).thenAnswer(inv -> inv.getArgument(0));

        DeliveryFeeRule saved = service.update(
                4L,
                new DeliveryFeeRuleInputRequest(
                        bd("30"),
                        bd("150"),
                        bd("75000"),
                        bd("0"),
                        DeliveryFeeHandler.BUS,
                        true,
                        "Cước tham chiếu",
                        true,
                        40));

        assertThat(saved.getFee()).isEqualByComparingTo("75000");
        assertThat(saved.getHandler()).isEqualTo(DeliveryFeeHandler.BUS);
        assertThat(saved.isCustomerPaysCarrier()).isTrue();
        assertThat(saved.getToKm()).isEqualByComparingTo("150.00");
    }

    @Test
    void syncBusTiers_keepsNonZeroCarrierFee() {
        DeliveryFeeRule bus = busRule(bd("60000"));
        when(feeRuleRepository.findAll()).thenReturn(List.of(bus));

        int updated = service.syncBusTiersToMaxDeliveryKm();

        // toKm / shape may already match → 0 writes; fee must stay.
        assertThat(updated).isGreaterThanOrEqualTo(0);
        assertThat(bus.getFee()).isEqualByComparingTo("60000");
        assertThat(bus.getHandler()).isEqualTo(DeliveryFeeHandler.BUS);
    }

    @Test
    void syncBusTiers_doesNotZeroFeeWhenNormalizingToKm() {
        DeliveryFeeRule bus = busRule(bd("45000"));
        bus.setToKm(bd("120")); // lệch max → sync phải chỉnh toKm, không đụng fee
        when(feeRuleRepository.findAll()).thenReturn(List.of(bus));
        AtomicReference<DeliveryFeeRule> saved = new AtomicReference<>();
        when(feeRuleRepository.save(any(DeliveryFeeRule.class))).thenAnswer(inv -> {
            DeliveryFeeRule rule = inv.getArgument(0);
            saved.set(rule);
            return rule;
        });

        int updated = service.syncBusTiersToMaxDeliveryKm();

        assertThat(updated).isEqualTo(1);
        ArgumentCaptor<DeliveryFeeRule> captor = ArgumentCaptor.forClass(DeliveryFeeRule.class);
        verify(feeRuleRepository).save(captor.capture());
        assertThat(captor.getValue().getFee()).isEqualByComparingTo("45000");
        assertThat(captor.getValue().getToKm()).isEqualByComparingTo("150.00");
        assertThat(saved.get().getFee()).isEqualByComparingTo("45000");
    }

    private static DeliveryFeeRule busRule(BigDecimal fee) {
        DeliveryFeeRule rule = new DeliveryFeeRule();
        rule.setFromKm(bd("30"));
        rule.setToKm(bd("150.00"));
        rule.setFee(fee);
        rule.setPerKmOver(bd("0"));
        rule.setHandler(DeliveryFeeHandler.BUS);
        rule.setCustomerPaysCarrier(true);
        rule.setNote("Người nhận trả cước thẳng cho nhà xe khi nhận hàng.");
        rule.setActive(true);
        rule.setSortOrder(40);
        return rule;
    }

    private static BigDecimal bd(String v) {
        return new BigDecimal(v);
    }
}
