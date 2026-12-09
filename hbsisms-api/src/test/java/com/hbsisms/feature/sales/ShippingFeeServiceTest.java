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
    void quote_atHandoffKm_bus_showsConfiguredCarrierFee() {
        var q = service.quote(new BigDecimal("30"), true, new BigDecimal("100000"));
        assertThat(q.allowed()).isTrue();
        assertThat(q.fee()).isEqualByComparingTo("0.00");
        assertThat(q.feeBeforeWaiver()).isEqualByComparingTo("50000.00");
        assertThat(q.waived()).isFalse();
        assertThat(q.handler()).isEqualTo(DeliveryFeeHandler.BUS);
        assertThat(q.customerPaysCarrier()).isTrue();
        assertThat(q.notice()).isEqualTo(ShippingFeeService.BUS_PAY_OUTSIDE_NOTICE);
    }

    @Test
    void quote_40km_bus_zeroShopFee_showsConfiguredCarrierFee() {
        var q = service.quote(new BigDecimal("40"), true, new BigDecimal("100000"));
        assertThat(q.allowed()).isTrue();
        assertThat(q.fee()).isEqualByComparingTo("0.00");
        assertThat(q.feeBeforeWaiver()).isEqualByComparingTo("50000.00");
        assertThat(q.waived()).isFalse();
        assertThat(q.handler()).isEqualTo(DeliveryFeeHandler.BUS);
        assertThat(q.customerPaysCarrier()).isTrue();
        assertThat(q.notice()).isEqualTo(ShippingFeeService.BUS_PAY_OUTSIDE_NOTICE);
        assertThat(q.notice()).contains("cước nhà xe thanh toán trực tiếp");
    }

    @Test
    void quote_handoff_withoutBusTier_usesMatchedShopFeeAsCarrierReference() {
        when(feeRuleRepository.findByActiveTrueOrderBySortOrderAscIdAsc())
                .thenReturn(List.of(
                        rule("0", "8", "20000", "0", DeliveryFeeHandler.SHOP, false, 10),
                        rule("8", "15", "35000", "0", DeliveryFeeHandler.SHOP, false, 20),
                        rule("15", "30", "50000", "0", DeliveryFeeHandler.SHOP, false, 30),
                        // Bậc xa vẫn SHOP (chưa sync BUS) nhưng fee 60k — handoff vẫn phải hiện tham chiếu.
                        rule("30", "150", "60000", "0", DeliveryFeeHandler.SHOP, false, 40)));

        var q = service.quote(new BigDecimal("45"), true, new BigDecimal("100000"));

        assertThat(q.customerPaysCarrier()).isTrue();
        assertThat(q.fee()).isEqualByComparingTo("0.00");
        assertThat(q.feeBeforeWaiver()).isEqualByComparingTo("60000.00");
    }

    @Test
    void quote_busRuleToKmTooNarrow_fallsBackToNearestBusFee() {
        when(feeRuleRepository.findByActiveTrueOrderBySortOrderAscIdAsc())
                .thenReturn(List.of(
                        rule("0", "30", "50000", "0", DeliveryFeeHandler.SHOP, false, 10),
                        rule("30", "35", "60000", "0", DeliveryFeeHandler.BUS, true, 40)));

        var q = service.quote(new BigDecimal("50"), true, new BigDecimal("100000"));

        assertThat(q.customerPaysCarrier()).isTrue();
        assertThat(q.fee()).isEqualByComparingTo("0.00");
        assertThat(q.feeBeforeWaiver()).isEqualByComparingTo("60000.00");
    }

    @Test
    void quote_justUnderHandoff_stillShop() {
        var q = service.quote(new BigDecimal("29.99"), true, new BigDecimal("100000"));
        assertThat(q.fee()).isEqualByComparingTo("50000.00");
        assertThat(q.handler()).isEqualTo(DeliveryFeeHandler.SHOP);
        assertThat(q.customerPaysCarrier()).isFalse();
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
                rule("30", "150", "50000", "0", DeliveryFeeHandler.BUS, true, 40));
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
            r.setNote("Người nhận trả cước thẳng cho nhà xe khi nhận hàng.");
        }
        r.setActive(true);
        r.setSortOrder(sort);
        return r;
    }
}
