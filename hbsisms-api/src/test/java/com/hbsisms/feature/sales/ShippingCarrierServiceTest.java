package com.hbsisms.feature.sales;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.hbsisms.feature.role.AppRole;
import com.hbsisms.feature.role.DefaultRoles;
import com.hbsisms.feature.sales.dto.CarrierStopSuggestResponse;
import com.hbsisms.feature.sales.dto.ShippingCarrierDriverInputRequest;
import com.hbsisms.feature.sales.dto.StaffShipperOptionResponse;
import com.hbsisms.feature.user.AppUser;
import com.hbsisms.feature.user.UserRepository;
import com.hbsisms.feature.user.UserType;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class ShippingCarrierServiceTest {

    @Mock
    private ShippingCarrierRepository carrierRepository;
    @Mock
    private ShippingCarrierStopRepository stopRepository;
    @Mock
    private ShippingCarrierDriverRepository driverRepository;
    @Mock
    private DeliveryRepository deliveryRepository;
    @Mock
    private UserRepository userRepository;

    private ShippingCarrierService service;

    @BeforeEach
    void setUp() {
        service = new ShippingCarrierService(
                carrierRepository, stopRepository, driverRepository, deliveryRepository, userRepository);
    }

    @Test
    void staffOptions_onlyActiveSalesAndWarehouse_sortedByName() {
        AppUser salesB = staff(3L, "Bình Sales", DefaultRoles.SALES);
        AppUser salesA = staff(5L, "An Sales", DefaultRoles.SALES);
        when(userRepository.findByRole_CodeInAndActiveTrue(Set.of(DefaultRoles.SALES, DefaultRoles.WAREHOUSE)))
                .thenReturn(List.of(salesB, salesA));

        List<StaffShipperOptionResponse> options = service.staffOptions();

        assertThat(options).extracting(StaffShipperOptionResponse::fullName)
                .containsExactly("An Sales", "Bình Sales");
        assertThat(options).extracting(StaffShipperOptionResponse::id).containsExactly(5L, 3L);
        verify(userRepository).findByRole_CodeInAndActiveTrue(Set.of(DefaultRoles.SALES, DefaultRoles.WAREHOUSE));
    }

    @Test
    void suggestForDelivery_picksNearestStopPerCarrier_sortedByKm() {
        SalesOrder order = new SalesOrder();
        order.setShipLat(new BigDecimal("20.850000"));
        order.setShipLng(new BigDecimal("106.680000"));
        Delivery delivery = new Delivery();
        setId(delivery, 10L);
        delivery.setOrder(order);
        when(deliveryRepository.findById(10L)).thenReturn(Optional.of(delivery));

        ShippingCarrier near = carrier(1L, "Hải Âu", "HP");
        ShippingCarrier far = carrier(2L, "Hoàng Long", "NB");
        ShippingCarrierStop nearStop = stop(11L, near, "Bến gần", "20.840000", "106.670000");
        ShippingCarrierStop farStop = stop(22L, far, "Bến xa", "21.000000", "106.000000");
        when(stopRepository.findByCarrier_ActiveTrueAndActiveTrueOrderByCarrier_SortOrderAscIdAsc())
                .thenReturn(List.of(nearStop, farStop));

        List<CarrierStopSuggestResponse> suggestions = service.suggestForDelivery(10L);

        assertThat(suggestions).hasSize(2);
        assertThat(suggestions.get(0).carrierId()).isEqualTo(1L);
        assertThat(suggestions.get(0).stopId()).isEqualTo(11L);
        assertThat(suggestions.get(0).distanceKm()).isLessThan(suggestions.get(1).distanceKm());
        assertThat(suggestions.get(1).carrierId()).isEqualTo(2L);
    }

    @Test
    void createDriver_normalizesPhoneAndPlate() {
        when(carrierRepository.findById(1L)).thenReturn(Optional.of(carrier(1L, "Hải Âu", "HP")));
        when(driverRepository.findFirstByCarrier_IdAndPhone(1L, "0912345678")).thenReturn(Optional.empty());
        when(driverRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        ShippingCarrierDriver driver = service.createDriver(
                1L, new ShippingCarrierDriverInputRequest(" Anh Hùng ", "+84 912.345.678", "15b-123.45"));

        assertThat(driver.getName()).isEqualTo("Anh Hùng");
        assertThat(driver.getPhone()).isEqualTo("0912345678");
        assertThat(driver.getLicensePlate()).isEqualTo("15B-123.45");
        assertThat(driver.getCarrier().getId()).isEqualTo(1L);
    }

    @Test
    void createDriver_rejectsInvalidAndDuplicatePhone() {
        ShippingCarrier carrier = carrier(1L, "Hải Âu", "HP");
        when(carrierRepository.findById(1L)).thenReturn(Optional.of(carrier));
        ShippingCarrierDriver existing = new ShippingCarrierDriver();
        setId(existing, 5L);
        existing.setName("Anh Hùng");
        when(driverRepository.findFirstByCarrier_IdAndPhone(1L, "0912345678")).thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> service.createDriver(
                        1L, new ShippingCarrierDriverInputRequest("Nam", "12345", null)))
                .hasMessageContaining("di động");
        assertThatThrownBy(() -> service.createDriver(
                        1L, new ShippingCarrierDriverInputRequest("Nam", "0912345678", null)))
                .hasMessageContaining("đã có");
        verify(driverRepository, never()).save(any());
    }

    @Test
    void requireDriverOfCarrier_rejectsMissingOrOtherCarrier() {
        when(driverRepository.findByIdAndCarrier_Id(5L, 2L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.requireDriverOfCarrier(2L, null)).hasMessageContaining("chọn tài xế");
        assertThatThrownBy(() -> service.requireDriverOfCarrier(2L, 5L)).hasMessageContaining("Tài xế");
    }

    @Test
    void delete_blockedWhenCarrierHasDeliveries() {
        ShippingCarrier used = carrier(1L, "Hải Âu", "HP");
        ShippingCarrier unused = carrier(2L, "Hoàng Long", "NB");
        when(carrierRepository.findById(1L)).thenReturn(Optional.of(used));
        when(carrierRepository.findById(2L)).thenReturn(Optional.of(unused));
        when(carrierRepository.findIdsWithDeliveries()).thenReturn(Set.of(1L));

        assertThatThrownBy(() -> service.delete(1L)).hasMessageContaining("Ngừng dùng");
        service.delete(2L);

        verify(carrierRepository, never()).delete(used);
        verify(carrierRepository).delete(unused);
    }

    private static ShippingCarrier carrier(long id, String name, String route) {
        ShippingCarrier carrier = new ShippingCarrier();
        setId(carrier, id);
        carrier.setName(name);
        carrier.setRoute(route);
        carrier.setActive(true);
        carrier.setSortOrder((int) id * 10);
        return carrier;
    }

    private static ShippingCarrierStop stop(
            long id, ShippingCarrier carrier, String name, String lat, String lng) {
        ShippingCarrierStop stop = new ShippingCarrierStop();
        setId(stop, id);
        stop.setCarrier(carrier);
        stop.setName(name);
        stop.setAddressText(name + " addr");
        stop.setLatitude(new BigDecimal(lat));
        stop.setLongitude(new BigDecimal(lng));
        stop.setActive(true);
        return stop;
    }

    private static AppUser staff(long id, String name, String roleCode) {
        AppUser user = new AppUser();
        setId(user, id);
        user.setFullName(name);
        user.setEmployeeCode("NV-" + id);
        user.setUserType(UserType.STAFF);
        user.setActive(true);
        user.setRole(new AppRole(roleCode, roleCode, List.of()));
        return user;
    }

    private static void setId(Object entity, long id) {
        try {
            var field = entity.getClass().getDeclaredField("id");
            field.setAccessible(true);
            field.set(entity, id);
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
