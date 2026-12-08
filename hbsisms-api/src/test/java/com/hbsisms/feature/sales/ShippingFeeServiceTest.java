package com.hbsisms.feature.sales;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

import com.hbsisms.feature.customer.CustomerAddress;
import com.hbsisms.feature.customer.CustomerAddressRepository;
import com.hbsisms.feature.goong.DistanceResult;
import com.hbsisms.feature.goong.GoongGeocodeService;
import com.hbsisms.feature.system.AppConfigService;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class ShippingFeeServiceTest {

    @Mock
    private DeliveryFeeRuleRepository feeRuleRepository;
    @Mock
    private CustomerAddressRepository customerAddressRepository;
    @Mock
    private AppConfigService appConfigService;
    @Mock
    private GoongGeocodeService goongGeocodeService;

    private ShippingFeeService service;

    @BeforeEach
    void setUp() {
        service = new ShippingFeeService(
                feeRuleRepository, customerAddressRepository, appConfigService, goongGeocodeService);
        lenient().when(appConfigService.alwaysFreeShipMaxKm()).thenReturn(3);
        lenient().when(appConfigService.freeShipMaxKm()).thenReturn(8);
        lenient().when(appConfigService.freeShipThreshold()).thenReturn(500_000);
        lenient().when(appConfigService.busHandoffKm()).thenReturn(30);
        lenient().when(appConfigService.busFeeNotice())
                .thenReturn(AppConfigService.DEFAULT_BUS_FEE_NOTICE);
        lenient().when(appConfigService.maxDeliveryKmOrNull()).thenReturn(150);
        lenient().when(feeRuleRepository.findByActiveTrueOrderBySortOrderAscIdAsc()).thenReturn(defaultRules());
    }

    @Test
    void quote_withinAlwaysFreeKm_waivesRegardlessOfSubtotal() {
        var q = service.quote(new BigDecimal("2.5"), true, new BigDecimal("50000"));
        assertThat(q.allowed()).isTrue();
        assertThat(q.fee()).isEqualByComparingTo("0.00");
        assertThat(q.waived()).isTrue();
        assertThat(q.handler()).isEqualTo(DeliveryFeeHandler.SHOP);
        assertThat(q.customerPaysCarrier()).isFalse();
        assertThat(q.requiresManualQuote()).isFalse();
    }

    @Test
    void quote_atAlwaysFreeBoundary_waives() {
        var q = service.quote(new BigDecimal("3"), true, new BigDecimal("10000"));
        assertThat(q.fee()).isEqualByComparingTo("0.00");
        assertThat(q.waived()).isTrue();
    }

    @Test
    void quote_justOverAlwaysFree_underThreshold_charges() {
        var q = service.quote(new BigDecimal("3.01"), true, new BigDecimal("300000"));
        assertThat(q.fee()).isEqualByComparingTo("20000.00");
        assertThat(q.waived()).isFalse();
        assertThat(q.handler()).isEqualTo(DeliveryFeeHandler.SHOP);
    }

    @Test
    void quote_alwaysFreeDisabled_chargesNearDistance() {
        when(appConfigService.alwaysFreeShipMaxKm()).thenReturn(0);
        var q = service.quote(new BigDecimal("2"), true, new BigDecimal("100000"));
        assertThat(q.fee()).isEqualByComparingTo("20000.00");
        assertThat(q.waived()).isFalse();
    }

    @Test
    void quote_within8km_underThreshold_charges20k() {
        var q = service.quote(new BigDecimal("5"), true, new BigDecimal("300000"));
        assertThat(q.allowed()).isTrue();
        assertThat(q.fee()).isEqualByComparingTo("20000.00");
        assertThat(q.waived()).isFalse();
        assertThat(q.payer()).isEqualTo(ShippingFeePayer.CUSTOMER);
    }

    @Test
    void quote_within8km_overThreshold_waives() {
        var q = service.quote(new BigDecimal("5"), true, new BigDecimal("600000"));
        assertThat(q.fee()).isEqualByComparingTo("0.00");
        assertThat(q.waived()).isTrue();
        assertThat(q.waivedAmount()).isEqualByComparingTo("20000.00");
        assertThat(q.payer()).isEqualTo(ShippingFeePayer.SHOP);
    }

    @Test
    void quote_12km_charges35k() {
        var q = service.quote(new BigDecimal("12"), true, new BigDecimal("100000"));
        assertThat(q.fee()).isEqualByComparingTo("35000.00");
        assertThat(q.waived()).isFalse();
        assertThat(q.handler()).isEqualTo(DeliveryFeeHandler.SHOP);
    }

    @Test
    void quote_20km_charges50k_shopStaff() {
        var q = service.quote(new BigDecimal("20"), true, new BigDecimal("100000"));
        assertThat(q.fee()).isEqualByComparingTo("50000.00");
        assertThat(q.handler()).isEqualTo(DeliveryFeeHandler.SHOP);
        assertThat(q.customerPaysCarrier()).isFalse();
    }

    @Test
    void quote_40km_bus_zeroShopFee_withNotice() {
        var q = service.quote(new BigDecimal("40"), true, new BigDecimal("100000"));
        assertThat(q.allowed()).isTrue();
        assertThat(q.fee()).isEqualByComparingTo("0.00");
        assertThat(q.waived()).isFalse();
        assertThat(q.handler()).isEqualTo(DeliveryFeeHandler.BUS);
        assertThat(q.customerPaysCarrier()).isTrue();
        assertThat(q.requiresManualQuote()).isTrue();
        assertThat(q.notice()).contains("báo giá cước");
    }

    @Test
    void quote_atBusHandoff_requiresManualQuote() {
        var q = service.quote(new BigDecimal("30"), true, new BigDecimal("100000"));

        assertThat(q.allowed()).isTrue();
        assertThat(q.handler()).isEqualTo(DeliveryFeeHandler.BUS);
        assertThat(q.requiresManualQuote()).isTrue();
    }

    @Test
    void quote_blocksWhenOverMaxKm() {
        var q = service.quote(new BigDecimal("160"), true, new BigDecimal("100000"));
        assertThat(q.allowed()).isFalse();
        assertThat(q.blockReason()).contains("150");
    }

    @Test
    void partnerDelivery_fromCode_mapsToShop() {
        assertThat(FulfillmentMethod.fromCode("partner_delivery")).isEqualTo(FulfillmentMethod.SHOP_DELIVERY);
        assertThat(FulfillmentMethod.PARTNER_DELIVERY.normalized()).isEqualTo(FulfillmentMethod.SHOP_DELIVERY);
    }

    @Test
    void quoteForAddress_usesRoadDistanceWhenGoongReturns() {
        CustomerAddress address = new CustomerAddress();
        address.setLatitude(new BigDecimal("21.01"));
        address.setLongitude(new BigDecimal("105.52"));
        address.setDistanceKm(new BigDecimal("4.00"));
        when(customerAddressRepository.findById(7L)).thenReturn(Optional.of(address));
        when(goongGeocodeService.distanceTo(any()))
                .thenReturn(new DistanceResult(new BigDecimal("12.40"), false));

        var q = service.quoteForAddress(7L, new BigDecimal("100000"));

        assertThat(q.distanceKm()).isEqualByComparingTo("12.40");
        assertThat(q.distanceEstimated()).isFalse();
        assertThat(q.fee()).isEqualByComparingTo("35000.00");
    }

    @Test
    void quoteForAddress_fallsBackToStoredKmWhenNoCoords() {
        CustomerAddress address = new CustomerAddress();
        address.setDistanceKm(new BigDecimal("5.00"));
        when(customerAddressRepository.findById(8L)).thenReturn(Optional.of(address));

        var q = service.quoteForAddress(8L, new BigDecimal("100000"));

        assertThat(q.distanceKm()).isEqualByComparingTo("5.00");
        assertThat(q.distanceEstimated()).isTrue();
        assertThat(q.fee()).isEqualByComparingTo("20000.00");
    }

    private static List<DeliveryFeeRule> defaultRules() {
        return List.of(
                rule("0", "8", "20000", "0", DeliveryFeeHandler.SHOP, false, 10),
                rule("8", "15", "35000", "0", DeliveryFeeHandler.SHOP, false, 20),
                rule("15", "30", "50000", "0", DeliveryFeeHandler.SHOP, false, 30),
                rule("30", "150", "0", "0", DeliveryFeeHandler.BUS, true, 40));
    }

    private static DeliveryFeeRule rule(
            String from,
            String to,
            String fee,
            String per,
            DeliveryFeeHandler handler,
            boolean paysCarrier,
            int sort) {
        DeliveryFeeRule r = new DeliveryFeeRule();
        r.setFromKm(new BigDecimal(from));
        r.setToKm(to == null ? null : new BigDecimal(to));
        r.setFee(new BigDecimal(fee));
        r.setPerKmOver(new BigDecimal(per));
        r.setHandler(handler);
        r.setCustomerPaysCarrier(paysCarrier);
        if (paysCarrier) {
            r.setNote(AppConfigService.DEFAULT_BUS_FEE_NOTICE);
        }
        r.setActive(true);
        r.setSortOrder(sort);
        return r;
    }
}
