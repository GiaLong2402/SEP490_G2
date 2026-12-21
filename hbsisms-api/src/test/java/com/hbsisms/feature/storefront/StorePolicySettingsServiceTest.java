package com.hbsisms.feature.storefront;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import com.hbsisms.feature.sales.DeliveryFeeHandler;
import com.hbsisms.feature.sales.DeliveryFeeRule;
import com.hbsisms.feature.sales.DeliveryFeeRuleRepository;
import com.hbsisms.feature.storefront.dto.StorePolicySettingsResponse;
import com.hbsisms.feature.system.AppConfigService;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class StorePolicySettingsServiceTest {

    @Mock
    private AppConfigService appConfigService;
    @Mock
    private DeliveryFeeRuleRepository feeRuleRepository;

    private StorePolicySettingsService service;

    @BeforeEach
    void setUp() {
        service = new StorePolicySettingsService(appConfigService, feeRuleRepository);
    }

    @Test
    void get_mapsConfigAndActiveFeeBands() {
        when(appConfigService.alwaysFreeShipMaxKm()).thenReturn(2);
        when(appConfigService.freeShipMaxKm()).thenReturn(8);
        when(appConfigService.freeShipThreshold()).thenReturn(500_000);
        when(appConfigService.busHandoffKm()).thenReturn(30);
        when(appConfigService.maxDeliveryKmOrNull()).thenReturn(150);
        when(appConfigService.busFeeNotice()).thenReturn("Trả nhà xe trực tiếp");
        when(appConfigService.depositPercent()).thenReturn(30);
        when(appConfigService.depositPaymentHours()).thenReturn(24);
        when(appConfigService.largeOrderQtyThreshold()).thenReturn(50);
        when(appConfigService.largeOrderValueThreshold()).thenReturn(5_000_000);
        when(appConfigService.deliveryFailRefundPercent()).thenReturn(70);
        when(appConfigService.storeName()).thenReturn("Hải sản Hòa Bình");
        when(appConfigService.storeAddress()).thenReturn("12 Lạch Tray, Hải Phòng");
        when(appConfigService.storePhone()).thenReturn("0901234567");
        when(appConfigService.storeOpeningHours()).thenReturn(null);

        DeliveryFeeRule band = new DeliveryFeeRule();
        band.setFromKm(new BigDecimal("0"));
        band.setToKm(new BigDecimal("8"));
        band.setFee(new BigDecimal("15000"));
        band.setHandler(DeliveryFeeHandler.SHOP);
        band.setCustomerPaysCarrier(false);
        band.setNote(null);
        when(feeRuleRepository.findByActiveTrueOrderBySortOrderAscIdAsc()).thenReturn(List.of(band));

        StorePolicySettingsResponse result = service.get();

        assertThat(result.alwaysFreeShipMaxKm()).isEqualTo(2);
        assertThat(result.busHandoffKm()).isEqualTo(30);
        assertThat(result.maxDeliveryKm()).isEqualTo(150);
        assertThat(result.depositPercent()).isEqualTo(30);
        assertThat(result.depositPaymentHours()).isEqualTo(24);
        assertThat(result.deliveryFailRefundPercent()).isEqualTo(70);
        assertThat(result.feeBands()).hasSize(1);
        assertThat(result.feeBands().get(0).fee()).isEqualByComparingTo("15000");
        assertThat(result.feeBands().get(0).handler()).isEqualTo(DeliveryFeeHandler.SHOP);
        assertThat(result.storeAddress()).isEqualTo("12 Lạch Tray, Hải Phòng");
        assertThat(result.storePhone()).isEqualTo("0901234567");
        assertThat(result.storeOpeningHours()).isNull();
    }

    @Test
    void get_whenMaxDeliveryNull_usesDefault150() {
        when(appConfigService.alwaysFreeShipMaxKm()).thenReturn(3);
        when(appConfigService.freeShipMaxKm()).thenReturn(8);
        when(appConfigService.freeShipThreshold()).thenReturn(500_000);
        when(appConfigService.busHandoffKm()).thenReturn(30);
        when(appConfigService.maxDeliveryKmOrNull()).thenReturn(null);
        when(appConfigService.busFeeNotice()).thenReturn("");
        when(appConfigService.depositPercent()).thenReturn(30);
        when(appConfigService.depositPaymentHours()).thenReturn(24);
        when(appConfigService.largeOrderQtyThreshold()).thenReturn(50);
        when(appConfigService.largeOrderValueThreshold()).thenReturn(5_000_000);
        when(feeRuleRepository.findByActiveTrueOrderBySortOrderAscIdAsc()).thenReturn(List.of());

        StorePolicySettingsResponse result = service.get();

        assertThat(result.maxDeliveryKm()).isEqualTo(150);
        assertThat(result.feeBands()).isEmpty();
    }
}
