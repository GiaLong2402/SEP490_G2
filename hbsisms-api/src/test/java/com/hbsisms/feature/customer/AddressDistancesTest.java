package com.hbsisms.feature.customer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.hbsisms.feature.goong.DistanceResult;
import com.hbsisms.feature.goong.GeoPoint;
import com.hbsisms.feature.goong.GoongGeocodeService;
import java.math.BigDecimal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Đường đi Goong trước, chim bay sau — và chim bay không bao giờ đè km đường đi. */
class AddressDistancesTest {

    private GoongGeocodeService goong;

    @BeforeEach
    void setUp() {
        goong = mock(GoongGeocodeService.class);
        when(goong.deliveryRadiusKm()).thenReturn(BigDecimal.valueOf(8));
    }

    private static CustomerAddress pinned(String km, boolean estimated) {
        CustomerAddress a = new CustomerAddress();
        a.setLatitude(new BigDecimal("21.000000"));
        a.setLongitude(new BigDecimal("105.500000"));
        a.setDistanceKm(km == null ? null : new BigDecimal(km));
        a.setDistanceEstimated(estimated);
        return a;
    }

    @Test
    void resolve_storedRoadKm_usedWithoutCallingGoong() {
        CustomerAddress a = pinned("12.30", false);

        DistanceResult r = AddressDistances.resolve(a, goong);

        assertThat(r.distanceKm()).isEqualByComparingTo("12.30");
        assertThat(r.estimated()).isFalse();
        verify(goong, never()).distanceTo(any());
    }

    @Test
    void resolve_estimatedKm_retriesGoong_andUpgradesToRoad() {
        CustomerAddress a = pinned("9.00", true);
        when(goong.distanceTo(any())).thenReturn(new DistanceResult(new BigDecimal("12.30"), false));

        DistanceResult r = AddressDistances.resolve(a, goong);

        assertThat(r.estimated()).isFalse();
        assertThat(a.getDistanceKm()).isEqualByComparingTo("12.30");
        assertThat(a.isDistanceEstimated()).isFalse();
        assertThat(a.isInDeliveryRadius()).isFalse();
    }

    @Test
    void resolve_noPin_usesManualKmAsEstimated() {
        CustomerAddress a = new CustomerAddress();
        a.setDistanceKm(new BigDecimal("5.00"));

        DistanceResult r = AddressDistances.resolve(a, goong);

        assertThat(r.distanceKm()).isEqualByComparingTo("5.00");
        assertThat(r.estimated()).isTrue();
    }

    @Test
    void recompute_samePin_goongDown_keepsRoadKm() {
        CustomerAddress a = pinned("12.30", false);
        when(goong.distanceTo(any())).thenReturn(new DistanceResult(new BigDecimal("9.00"), true));

        AddressDistances.recompute(a, new GeoPoint(new BigDecimal("21.0000001"), new BigDecimal("105.5")), goong);

        assertThat(a.getDistanceKm()).isEqualByComparingTo("12.30");
        assertThat(a.isDistanceEstimated()).isFalse();
    }

    @Test
    void recompute_movedPin_goongDown_usesAirAsEstimated() {
        CustomerAddress a = pinned("12.30", false);
        when(goong.distanceTo(any())).thenReturn(new DistanceResult(new BigDecimal("4.00"), true));

        AddressDistances.recompute(a, new GeoPoint(new BigDecimal("21.010000"), new BigDecimal("105.510000")), goong);

        assertThat(a.getDistanceKm()).isEqualByComparingTo("4.00");
        assertThat(a.isDistanceEstimated()).isTrue();
        assertThat(a.isInDeliveryRadius()).isTrue();
    }
}
