package com.hbsisms.feature.sales;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.hbsisms.common.exception.ApiException;
import com.hbsisms.feature.customer.Customer;
import com.hbsisms.feature.customer.CustomerAddress;
import com.hbsisms.feature.customer.CustomerAddressRepository;
import com.hbsisms.feature.payment.PaymentMethod;
import com.hbsisms.feature.payment.PaymentStatus;
import com.hbsisms.feature.sales.dto.DeliveryCreateRequest;
import com.hbsisms.feature.sales.dto.DeliveryUpdateRequest;
import com.hbsisms.feature.system.AppConfigService;
import com.hbsisms.feature.system.AuditLogService;
import com.hbsisms.feature.system.BusinessCodeService;
import com.hbsisms.feature.system.CustomerOrderNotifier;
import com.hbsisms.feature.user.AppUser;
import com.hbsisms.feature.user.UserRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

@ExtendWith(MockitoExtension.class)
class DeliveryServiceTest {

    @Mock
    private DeliveryRepository deliveryRepository;
    @Mock
    private SalesOrderRepository salesOrderRepository;
    @Mock
    private SalesOrderLineRepository salesOrderLineRepository;
    @Mock
    private OrderEventRepository orderEventRepository;
    @Mock
    private OrderAllocationService orderAllocationService;
    @Mock
    private SalesReturnRepository salesReturnRepository;
    @Mock
    private UserRepository userRepository;
    @Mock
    private CustomerAddressRepository customerAddressRepository;
    @Mock
    private BusinessCodeService businessCodeService;
    @Mock
    private AuditLogService auditLogService;
    @Mock
    private ShippingFeeService shippingFeeService;
    @Mock
    private ShippingCarrierService shippingCarrierService;
    @Mock
    private AppConfigService appConfigService;

    private DeliveryService service;
    private final Clock clock = Clock.fixed(Instant.parse("2026-11-15T10:00:00Z"), ZoneOffset.UTC);
    private AppUser actor;

    @BeforeEach
    void setUp() {
        service = new DeliveryService(
                deliveryRepository,
                salesOrderRepository,
                salesOrderLineRepository,
                orderEventRepository,
                orderAllocationService,
                salesReturnRepository,
                userRepository,
                customerAddressRepository,
                businessCodeService,
                auditLogService,
                shippingFeeService,
                shippingCarrierService,
                appConfigService,
                clock);
        lenient().when(appConfigService.busHandoffKm()).thenReturn(30);
        actor = new AppUser();
        setId(actor, 9L);
        actor.setFullName("Shipper");
    }

    @Test
    void update_deliveredWhenCodUnpaid_returns409() {
        SalesOrder order = order(20L, PaymentMethod.COD, PaymentStatus.UNPAID, OrderState.TO_SHIP);
        Delivery delivery = delivery(30L, order, DeliveryState.GOING);
        when(deliveryRepository.findByIdForUpdate(30L)).thenReturn(Optional.of(delivery));
        when(userRepository.findById(9L)).thenReturn(Optional.of(actor));

        assertThatThrownBy(() -> service.update(30L, new DeliveryUpdateRequest(DeliveryState.DELIVERED, null), 9L))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(api.getMessage()).contains("COD");
                });
    }

    @Test
    void update_goingBeforeScheduledDate_returns409() {
        SalesOrder order = order(21L, PaymentMethod.BANK_TRANSFER, PaymentStatus.PAID, OrderState.TO_SHIP);
        Delivery delivery = delivery(31L, order, DeliveryState.READY);
        delivery.setScheduledDate(java.time.LocalDate.of(2026, 12, 1)); // clock = 2026-11-15
        when(deliveryRepository.findByIdForUpdate(31L)).thenReturn(Optional.of(delivery));
        when(userRepository.findById(9L)).thenReturn(Optional.of(actor));

        assertConflict(
                () -> service.update(31L, new DeliveryUpdateRequest(DeliveryState.GOING, null), 9L),
                "Chưa đến ngày giao");
        assertThat(delivery.getState()).isEqualTo(DeliveryState.READY);
    }

    @Test
    void update_goingOnScheduledDate_succeeds() {
        SalesOrder order = order(33L, PaymentMethod.BANK_TRANSFER, PaymentStatus.PAID, OrderState.TO_SHIP);
        Delivery delivery = delivery(34L, order, DeliveryState.READY);
        delivery.setScheduledDate(java.time.LocalDate.of(2026, 11, 15));
        when(deliveryRepository.findByIdForUpdate(34L)).thenReturn(Optional.of(delivery));
        when(userRepository.findById(9L)).thenReturn(Optional.of(actor));

        service.update(
                34L,
                new DeliveryUpdateRequest(
                        DeliveryState.GOING, null, ShipperType.STAFF, "Shipper Test", null, null, null),
                9L);

        assertThat(delivery.getState()).isEqualTo(DeliveryState.GOING);
        assertThat(delivery.getStartedAt()).isNotNull();
        assertThat(delivery.getShipperName()).isEqualTo("Shipper Test");
    }

    @Test
    void update_goingWhenUtcStillYesterdayButVnIsScheduledDay_succeeds() {
        // 17:30 UTC 09/12 = 00:30 VN 10/12 — trước đây LocalDate.now(UTC) chặn nhầm.
        DeliveryService vnEdgeService = new DeliveryService(
                deliveryRepository,
                salesOrderRepository,
                salesOrderLineRepository,
                orderEventRepository,
                orderAllocationService,
                salesReturnRepository,
                userRepository,
                customerAddressRepository,
                businessCodeService,
                auditLogService,
                shippingFeeService,
                shippingCarrierService,
                appConfigService,
                Clock.fixed(Instant.parse("2026-12-09T17:30:00Z"), ZoneOffset.UTC));
        SalesOrder order = order(35L, PaymentMethod.BANK_TRANSFER, PaymentStatus.PAID, OrderState.TO_SHIP);
        Delivery delivery = delivery(36L, order, DeliveryState.READY);
        delivery.setScheduledDate(java.time.LocalDate.of(2026, 12, 10));
        when(deliveryRepository.findByIdForUpdate(36L)).thenReturn(Optional.of(delivery));
        when(userRepository.findById(9L)).thenReturn(Optional.of(actor));

        vnEdgeService.update(
                36L,
                new DeliveryUpdateRequest(
                        DeliveryState.GOING, null, ShipperType.STAFF, "Shipper VN", null, null, null),
                9L);

        assertThat(delivery.getState()).isEqualTo(DeliveryState.GOING);
    }

    @Test
    void update_deliveredWhenCodPaid_succeeds() {
        SalesOrder order = order(22L, PaymentMethod.COD, PaymentStatus.PAID, OrderState.TO_SHIP);
        Delivery delivery = delivery(32L, order, DeliveryState.GOING);
        SalesOrderLine line = new SalesOrderLine();
        setId(line, 40L);
        line.setQtyKhay(1);
        when(deliveryRepository.findByIdForUpdate(32L)).thenReturn(Optional.of(delivery));
        when(userRepository.findById(9L)).thenReturn(Optional.of(actor));
        when(salesOrderLineRepository.findByOrder_IdOrderByIdAsc(22L)).thenReturn(List.of(line));
        when(deliveryRepository.findByOrder_IdOrderByIdAsc(22L)).thenReturn(List.of(delivery));
        when(salesOrderRepository.findById(22L)).thenReturn(Optional.of(order));

        service.update(32L, markDelivered(), 9L);

        assertThat(delivery.getState()).isEqualTo(DeliveryState.DELIVERED);
        assertThat(delivery.getProofImageUrls()).isEqualTo(SAMPLE_PROOF);
        assertThat(order.getState()).isEqualTo(OrderState.DELIVERED);
        verify(orderAllocationService).issueOutHeldForOrder(eq(order), eq(9L));
        verify(deliveryRepository).save(delivery);
    }

    // ---- Bắt đầu giao: bắt buộc người giao ----

    @Test
    void start_shopDelivery_withoutAssignee_rejects() {
        SalesOrder order = order(50L, PaymentMethod.CASH, PaymentStatus.PAID, OrderState.TO_SHIP);
        Delivery delivery = delivery(60L, order, DeliveryState.READY);
        when(deliveryRepository.findByIdForUpdate(60L)).thenReturn(Optional.of(delivery));
        when(userRepository.findById(9L)).thenReturn(Optional.of(actor));

        assertThatThrownBy(() -> service.update(60L, new DeliveryUpdateRequest(DeliveryState.GOING, null), 9L))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("người giao");
    }

    @Test
    void start_shopDelivery_withShipper_goesGoing() {
        SalesOrder order = order(50L, PaymentMethod.CASH, PaymentStatus.PAID, OrderState.TO_SHIP);
        Delivery delivery = delivery(60L, order, DeliveryState.READY);
        when(deliveryRepository.findByIdForUpdate(60L)).thenReturn(Optional.of(delivery));
        when(userRepository.findById(9L)).thenReturn(Optional.of(actor));

        service.update(
                60L,
                new DeliveryUpdateRequest(
                        DeliveryState.GOING, null, ShipperType.STAFF, "Nguyễn Văn A", null, null, null),
                9L);

        assertThat(delivery.getState()).isEqualTo(DeliveryState.GOING);
        assertThat(delivery.getShipperType()).isEqualTo(ShipperType.STAFF);
        assertThat(delivery.getShipperName()).isEqualTo("Nguyễn Văn A");
        assertThat(delivery.getStartedAt()).isEqualTo(Instant.parse("2026-11-15T10:00:00Z"));
        assertThat(savedEvent().getDescription())
                .isEqualTo("Bắt đầu giao Đợt 1 · Giao tận nơi · Nhân viên · Nguyễn Văn A");
        verify(deliveryRepository).save(delivery);
    }

    @Test
    void start_webOrder_noLotWithMinShelfLife_returns409() {
        SalesOrder order = order(52L, PaymentMethod.PAYOS, PaymentStatus.PAID, OrderState.TO_SHIP);
        order.setChannel(SaleChannel.WEB);
        Delivery delivery = delivery(62L, order, DeliveryState.READY);
        when(deliveryRepository.findByIdForUpdate(62L)).thenReturn(Optional.of(delivery));
        when(userRepository.findById(9L)).thenReturn(Optional.of(actor));
        when(orderAllocationService.ensureHeldLotsMeetShelfLife(order, java.time.LocalDate.of(2026, 11, 15), 9L))
                .thenReturn(3);
        when(orderAllocationService.shelfLifeShortageMessage(3))
                .thenReturn("Thiếu 3 khay còn ≥15 ngày HSD — chưa thể giao");

        assertConflict(
                () -> service.update(
                        62L,
                        new DeliveryUpdateRequest(
                                DeliveryState.GOING, null, ShipperType.STAFF, "Nguyễn Văn A", null, null, null),
                        9L),
                "15 ngày HSD");
        assertThat(delivery.getState()).isEqualTo(DeliveryState.READY);
        verify(deliveryRepository, never()).save(any());
    }

    @Test
    void start_counterOrder_noLotWithMinShelfLife_returns409() {
        SalesOrder order = order(53L, PaymentMethod.CASH, PaymentStatus.PAID, OrderState.TO_SHIP);
        order.setChannel(SaleChannel.COUNTER);
        Delivery delivery = delivery(63L, order, DeliveryState.READY);
        when(deliveryRepository.findByIdForUpdate(63L)).thenReturn(Optional.of(delivery));
        when(userRepository.findById(9L)).thenReturn(Optional.of(actor));
        when(orderAllocationService.ensureHeldLotsMeetShelfLife(order, java.time.LocalDate.of(2026, 11, 15), 9L))
                .thenReturn(2);
        when(orderAllocationService.shelfLifeShortageMessage(2))
                .thenReturn("Thiếu 2 khay còn ≥15 ngày HSD — chưa thể giao");

        assertConflict(
                () -> service.update(
                        63L,
                        new DeliveryUpdateRequest(
                                DeliveryState.GOING, null, ShipperType.STAFF, "Nguyễn Văn A", null, null, null),
                        9L),
                "15 ngày HSD");
        assertThat(delivery.getState()).isEqualTo(DeliveryState.READY);
    }

    @Test
    void start_partnerDelivery_withCarrier_goesGoing() {
        SalesOrder order = order(51L, PaymentMethod.BANK_TRANSFER, PaymentStatus.PAID, OrderState.TO_SHIP);
        order.setShipLat(new java.math.BigDecimal("20.850000"));
        order.setShipLng(new java.math.BigDecimal("106.680000"));
        Delivery delivery = delivery(61L, order, DeliveryState.READY);
        delivery.setFulfillmentMethod(FulfillmentMethod.PARTNER_DELIVERY);
        when(deliveryRepository.findByIdForUpdate(61L)).thenReturn(Optional.of(delivery));
        when(userRepository.findById(9L)).thenReturn(Optional.of(actor));

        ShippingCarrier carrier = new ShippingCarrier();
        setId(carrier, 7L);
        carrier.setName("Grab Express");
        carrier.setPhone("0912345678");
        carrier.setActive(true);
        ShippingCarrierStop stop = new ShippingCarrierStop();
        setId(stop, 70L);
        stop.setCarrier(carrier);
        stop.setName("Bến Niệm Nghĩa");
        stop.setAddressText("Niệm Nghĩa, Lê Chân");
        stop.setLatitude(new java.math.BigDecimal("20.840000"));
        stop.setLongitude(new java.math.BigDecimal("106.670000"));
        stop.setActive(true);
        when(shippingCarrierService.requireActiveStop(70L)).thenReturn(stop);
        ShippingCarrierDriver driver = new ShippingCarrierDriver();
        driver.setName("Anh Hùng");
        driver.setPhone("0987654321");
        driver.setLicensePlate("15B-123.45");
        when(shippingCarrierService.requireDriverOfCarrier(7L, 700L)).thenReturn(driver);
        CustomerOrderNotifier notifier = mock(CustomerOrderNotifier.class);
        service.setCustomerOrderNotifier(notifier);

        service.update(
                61L,
                new DeliveryUpdateRequest(
                        DeliveryState.GOING, null, ShipperType.CARRIER, "Grab Express", null, null, null, 70L, 700L),
                9L);

        assertThat(delivery.getState()).isEqualTo(DeliveryState.GOING);
        assertThat(delivery.getPickupStopName()).isEqualTo("Bến Niệm Nghĩa");
        assertThat(delivery.getCarrierStopId()).isEqualTo(70L);
        assertThat(delivery.getCarrierId()).isNotNull();
        assertThat(delivery.getCarrierPhone()).isEqualTo("0912345678");
        // Sửa danh bạ sau khi gửi không đổi thông tin đã chụp trên chuyến.
        driver.setPhone("0900000000");
        assertThat(delivery.getDriverName()).isEqualTo("Anh Hùng");
        assertThat(delivery.getDriverPhone()).isEqualTo("0987654321");
        assertThat(delivery.getDriverLicensePlate()).isEqualTo("15B-123.45");
        verify(notifier)
                .notify(
                        eq(order),
                        eq("order-shipping"),
                        eq("Hàng đã gửi nhà xe"),
                        contains("đã gửi Grab Express, tài xế Anh Hùng 0987654321, biển số 15B-123.45."));
        assertThat(savedEvent().getDescription())
                .isEqualTo("Bắt đầu giao Đợt 1 · Giao tận nơi · Nhà xe · Grab Express");
    }

    @Test
    void start_carrierWithoutStop_rejects() {
        SalesOrder order = order(153L, PaymentMethod.BANK_TRANSFER, PaymentStatus.PAID, OrderState.TO_SHIP);
        Delivery delivery = delivery(163L, order, DeliveryState.READY);
        when(deliveryRepository.findByIdForUpdate(163L)).thenReturn(Optional.of(delivery));
        when(userRepository.findById(9L)).thenReturn(Optional.of(actor));
        when(shippingCarrierService.requireActiveStop(null))
                .thenThrow(ApiException.badRequest("Vui lòng chọn điểm dừng nhà xe"));

        assertThatThrownBy(
                        () -> service.update(
                                163L,
                                new DeliveryUpdateRequest(
                                        DeliveryState.GOING,
                                        null,
                                        ShipperType.CARRIER,
                                        "Nhà xe Hải Âu",
                                        null,
                                        null,
                                        null,
                                        null,
                                        null),
                                9L))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(api.getMessage()).contains("điểm dừng");
                });
    }

    @Test
    void start_beyondHandoffKm_rejectsStaffShipper() {
        SalesOrder order = order(52L, PaymentMethod.BANK_TRANSFER, PaymentStatus.PAID, OrderState.TO_SHIP);
        Delivery delivery = delivery(62L, order, DeliveryState.READY);
        delivery.setDistanceKm(new java.math.BigDecimal("64.61"));
        when(deliveryRepository.findByIdForUpdate(62L)).thenReturn(Optional.of(delivery));
        when(userRepository.findById(9L)).thenReturn(Optional.of(actor));

        assertThatThrownBy(
                        () -> service.update(
                                62L,
                                new DeliveryUpdateRequest(
                                        DeliveryState.GOING, null, ShipperType.STAFF, "NV Test", null, null, null),
                                9L))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(api.getMessage()).contains("nhà xe");
                });
        assertThat(delivery.getState()).isEqualTo(DeliveryState.READY);
    }

    @Test
    void start_belowHandoffKm_rejectsCarrier() {
        SalesOrder order = order(53L, PaymentMethod.BANK_TRANSFER, PaymentStatus.PAID, OrderState.TO_SHIP);
        Delivery delivery = delivery(63L, order, DeliveryState.READY);
        delivery.setDistanceKm(new java.math.BigDecimal("29.99"));
        when(deliveryRepository.findByIdForUpdate(63L)).thenReturn(Optional.of(delivery));
        when(userRepository.findById(9L)).thenReturn(Optional.of(actor));

        assertThatThrownBy(
                        () -> service.update(
                                63L,
                                new DeliveryUpdateRequest(
                                        DeliveryState.GOING, null, ShipperType.CARRIER, "Hải Âu", null, null, null, 70L, 700L),
                                9L))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("nhân viên cửa hàng");
        assertThat(delivery.getState()).isEqualTo(DeliveryState.READY);
    }

    @Test
    void start_exactlyHandoffKm_rejectsStaff() {
        SalesOrder order = order(54L, PaymentMethod.BANK_TRANSFER, PaymentStatus.PAID, OrderState.TO_SHIP);
        Delivery delivery = delivery(64L, order, DeliveryState.READY);
        delivery.setDistanceKm(new java.math.BigDecimal("30.00"));
        when(deliveryRepository.findByIdForUpdate(64L)).thenReturn(Optional.of(delivery));
        when(userRepository.findById(9L)).thenReturn(Optional.of(actor));

        assertThatThrownBy(
                        () -> service.update(
                                64L,
                                new DeliveryUpdateRequest(
                                        DeliveryState.GOING, null, ShipperType.STAFF, "NV Test", null, null, null),
                                9L))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("nhà xe");
    }

    @Test
    void start_belowHandoffKm_allowsStaff() {
        SalesOrder order = order(57L, PaymentMethod.BANK_TRANSFER, PaymentStatus.PAID, OrderState.TO_SHIP);
        Delivery delivery = delivery(67L, order, DeliveryState.READY);
        delivery.setDistanceKm(new java.math.BigDecimal("7.20"));
        when(deliveryRepository.findByIdForUpdate(67L)).thenReturn(Optional.of(delivery));
        when(userRepository.findById(9L)).thenReturn(Optional.of(actor));

        service.update(
                67L,
                new DeliveryUpdateRequest(DeliveryState.GOING, null, ShipperType.STAFF, "NV Test", null, null, null),
                9L);

        assertThat(delivery.getState()).isEqualTo(DeliveryState.GOING);
    }

    @Test
    void update_delivered_allowsAssigningShipper() {
        SalesOrder order = order(55L, PaymentMethod.CASH, PaymentStatus.PAID, OrderState.COMPLETED);
        Delivery delivery = delivery(65L, order, DeliveryState.DELIVERED);
        when(deliveryRepository.findByIdForUpdate(65L)).thenReturn(Optional.of(delivery));
        when(userRepository.findById(9L)).thenReturn(Optional.of(actor));

        service.update(
                65L,
                new DeliveryUpdateRequest(null, null, ShipperType.STAFF, "Nguyễn Văn A", null, null, null),
                9L);

        assertThat(delivery.getState()).isEqualTo(DeliveryState.DELIVERED);
        assertThat(delivery.getShipperType()).isEqualTo(ShipperType.STAFF);
        assertThat(delivery.getShipperName()).isEqualTo("Nguyễn Văn A");
        verify(deliveryRepository).save(delivery);
    }

    @Test
    void update_delivered_changingState_returns409() {
        SalesOrder order = order(56L, PaymentMethod.CASH, PaymentStatus.PAID, OrderState.COMPLETED);
        Delivery delivery = delivery(66L, order, DeliveryState.DELIVERED);
        when(deliveryRepository.findByIdForUpdate(66L)).thenReturn(Optional.of(delivery));

        assertConflict(
                () -> service.update(66L, new DeliveryUpdateRequest(DeliveryState.GOING, null), 9L),
                "đã hoàn tất");
    }

    @Test
    void start_pickup_hasNoGoingStep_returns409() {
        SalesOrder order = order(52L, PaymentMethod.CASH, PaymentStatus.PAID, OrderState.TO_SHIP);
        Delivery delivery = delivery(62L, order, DeliveryState.READY);
        delivery.setFulfillmentMethod(FulfillmentMethod.PICKUP);
        when(deliveryRepository.findByIdForUpdate(62L)).thenReturn(Optional.of(delivery));
        when(userRepository.findById(9L)).thenReturn(Optional.of(actor));

        assertConflict(() -> service.update(62L, new DeliveryUpdateRequest(DeliveryState.GOING, null), 9L),
                "Không thể chuyển");
        assertThat(delivery.getState()).isEqualTo(DeliveryState.READY);
        assertThat(delivery.getStartedAt()).isNull();
    }

    @Test
    void start_orderNotReadyToShip_returns409() {
        SalesOrder order = order(53L, PaymentMethod.CASH, PaymentStatus.PAID, OrderState.PREPARING);
        Delivery delivery = delivery(63L, order, DeliveryState.READY);
        when(deliveryRepository.findByIdForUpdate(63L)).thenReturn(Optional.of(delivery));
        when(userRepository.findById(9L)).thenReturn(Optional.of(actor));

        assertConflict(() -> service.update(63L, new DeliveryUpdateRequest(DeliveryState.GOING, null), 9L),
                "Chờ giao");
        assertThat(delivery.getState()).isEqualTo(DeliveryState.READY);
    }

    @Test
    void start_alreadyGoing_returns409_keepsStartedAt() {
        SalesOrder order = order(54L, PaymentMethod.CASH, PaymentStatus.PAID, OrderState.TO_SHIP);
        Delivery delivery = delivery(64L, order, DeliveryState.GOING);
        Instant firstStart = Instant.parse("2026-11-15T08:00:00Z");
        delivery.setStartedAt(firstStart);
        when(deliveryRepository.findByIdForUpdate(64L)).thenReturn(Optional.of(delivery));
        when(userRepository.findById(9L)).thenReturn(Optional.of(actor));

        assertConflict(() -> service.update(64L, new DeliveryUpdateRequest(DeliveryState.GOING, null), 9L),
                "Không thể chuyển");
        assertThat(delivery.getStartedAt()).isEqualTo(firstStart);
    }

    @Test
    void start_failedDelivery_returns409() {
        SalesOrder order = order(55L, PaymentMethod.CASH, PaymentStatus.PAID, OrderState.TO_SHIP);
        Delivery delivery = delivery(65L, order, DeliveryState.FAILED);
        when(deliveryRepository.findByIdForUpdate(65L)).thenReturn(Optional.of(delivery));

        assertConflict(() -> service.update(65L, new DeliveryUpdateRequest(DeliveryState.GOING, null), 9L),
                "đã thất bại");
    }

    @Test
    void update_deliveredDelivery_returns409() {
        SalesOrder order = order(56L, PaymentMethod.CASH, PaymentStatus.PAID, OrderState.DELIVERED);
        Delivery delivery = delivery(66L, order, DeliveryState.DELIVERED);
        when(deliveryRepository.findByIdForUpdate(66L)).thenReturn(Optional.of(delivery));

        assertConflict(() -> service.update(66L, new DeliveryUpdateRequest(DeliveryState.GOING, null), 9L), "hoàn tất");
    }

    @Test
    void update_noStateNoNote_returns400_withoutLoading() {
        assertThatThrownBy(() -> service.update(67L, new DeliveryUpdateRequest(null, "   "), 9L))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus()).isEqualTo(HttpStatus.BAD_REQUEST));
        verify(deliveryRepository, never()).findByIdForUpdate(any());
    }

    @Test
    void update_unknownDelivery_returns404() {
        when(deliveryRepository.findByIdForUpdate(68L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.update(68L, new DeliveryUpdateRequest(DeliveryState.GOING, null), 9L))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    @Test
    void update_noteOnly_onFailedDelivery_savesNoteWithoutStateChange() {
        SalesOrder order = order(57L, PaymentMethod.CASH, PaymentStatus.PAID, OrderState.TO_SHIP);
        Delivery delivery = delivery(69L, order, DeliveryState.FAILED);
        when(deliveryRepository.findByIdForUpdate(69L)).thenReturn(Optional.of(delivery));
        when(userRepository.findById(9L)).thenReturn(Optional.of(actor));

        service.update(69L, new DeliveryUpdateRequest(null, "  Khách hẹn chiều mai  "), 9L);

        assertThat(delivery.getState()).isEqualTo(DeliveryState.FAILED);
        assertThat(delivery.getNote()).isEqualTo("Khách hẹn chiều mai");
        verify(orderEventRepository, never()).save(any());
        verify(deliveryRepository).save(delivery);
    }

    @Test
    void methodLabel_matchesInternalWebTags() {
        assertThat(DeliveryService.methodLabel(FulfillmentMethod.SHOP_DELIVERY)).isEqualTo("Giao tận nơi");
        assertThat(DeliveryService.methodLabel(FulfillmentMethod.PICKUP)).isEqualTo("Nhận tại cửa hàng");
        assertThat(DeliveryService.methodLabel(FulfillmentMethod.PARTNER_DELIVERY)).isEqualTo("Giao tận nơi");
    }

    // ---- Inter 3 dòng 23 (sửa lỗi): đợt giao checkout web không có danh sách hàng = giao trọn đơn ----

    @Test
    void delivered_webDeliveryWithoutItems_marksOrderDeliveredAndIssuesStock() {
        SalesOrder order = order(70L, PaymentMethod.PAYOS, PaymentStatus.PAID, OrderState.TO_SHIP);
        order.setChannel(SaleChannel.WEB);
        Delivery delivery = delivery(80L, order, DeliveryState.GOING);
        delivery.setItems(List.of());
        when(deliveryRepository.findByIdForUpdate(80L)).thenReturn(Optional.of(delivery));
        when(userRepository.findById(9L)).thenReturn(Optional.of(actor));
        when(salesOrderLineRepository.findByOrder_IdOrderByIdAsc(70L)).thenReturn(List.of(line(71L, 3), line(72L, 2)));
        when(deliveryRepository.findByOrder_IdOrderByIdAsc(70L)).thenReturn(List.of(delivery));
        when(salesOrderRepository.findById(70L)).thenReturn(Optional.of(order));

        service.update(80L, markDelivered(), 9L);

        assertThat(delivery.getState()).isEqualTo(DeliveryState.DELIVERED);
        assertThat(delivery.getDeliveredAt()).isEqualTo(Instant.parse("2026-11-15T10:00:00Z"));
        assertThat(order.getState()).isEqualTo(OrderState.DELIVERED);
        verify(orderAllocationService).issueOutHeldForOrder(eq(order), eq(9L));
        assertThat(savedEventDescriptions()).contains("Đã giao đủ hàng");
        assertThat(savedEventDescriptions()).doesNotContain("Hoàn tất đơn");
    }

    @Test
    void delivered_webPickupWithoutItems_customerReceived_completesOrder() {
        SalesOrder order = order(73L, PaymentMethod.PAYOS, PaymentStatus.PAID, OrderState.TO_SHIP);
        order.setChannel(SaleChannel.WEB);
        order.setFulfillmentMethod(FulfillmentMethod.PICKUP);
        Delivery delivery = delivery(81L, order, DeliveryState.READY);
        delivery.setFulfillmentMethod(FulfillmentMethod.PICKUP);
        delivery.setItems(List.of());
        when(deliveryRepository.findByIdForUpdate(81L)).thenReturn(Optional.of(delivery));
        when(userRepository.findById(9L)).thenReturn(Optional.of(actor));
        when(salesOrderLineRepository.findByOrder_IdOrderByIdAsc(73L)).thenReturn(List.of(line(74L, 1)));
        when(deliveryRepository.findByOrder_IdOrderByIdAsc(73L)).thenReturn(List.of(delivery));
        when(salesOrderRepository.findById(73L)).thenReturn(Optional.of(order));

        service.update(81L, markDelivered(), 9L);

        assertThat(order.getState()).isEqualTo(OrderState.COMPLETED);
        verify(orderAllocationService).issueOutHeldForOrder(eq(order), eq(9L));
        assertThat(savedEventDescriptions())
                .anyMatch(s -> s.startsWith("Khách đã nhận Đợt 1"))
                .contains("Khách đã nhận tại quầy — hoàn tất đơn")
                .doesNotContain("Đã giao đủ hàng");
    }

    @Test
    void delivered_pickupWithoutProof_completesOrder() {
        SalesOrder order = order(76L, PaymentMethod.CASH, PaymentStatus.PAID, OrderState.TO_SHIP);
        order.setFulfillmentMethod(FulfillmentMethod.PICKUP);
        Delivery delivery = delivery(84L, order, DeliveryState.READY);
        delivery.setFulfillmentMethod(FulfillmentMethod.PICKUP);
        when(deliveryRepository.findByIdForUpdate(84L)).thenReturn(Optional.of(delivery));
        when(userRepository.findById(9L)).thenReturn(Optional.of(actor));
        when(salesOrderLineRepository.findByOrder_IdOrderByIdAsc(76L)).thenReturn(List.of(line(40L, 1)));
        when(deliveryRepository.findByOrder_IdOrderByIdAsc(76L)).thenReturn(List.of(delivery));
        when(salesOrderRepository.findById(76L)).thenReturn(Optional.of(order));

        service.update(84L, new DeliveryUpdateRequest(DeliveryState.DELIVERED, null), 9L);

        assertThat(delivery.getState()).isEqualTo(DeliveryState.DELIVERED);
        assertThat(order.getState()).isEqualTo(OrderState.COMPLETED);
    }

    @Test
    void delivered_webRedeliveryAfterFailed_withoutItems_marksOrderDelivered() {
        SalesOrder order = order(75L, PaymentMethod.PAYOS, PaymentStatus.PAID, OrderState.TO_SHIP);
        order.setChannel(SaleChannel.WEB);
        Delivery failed = delivery(82L, order, DeliveryState.FAILED);
        failed.setItems(List.of());
        Delivery retry = delivery(83L, order, DeliveryState.GOING);
        retry.setItems(List.of());
        when(deliveryRepository.findByIdForUpdate(83L)).thenReturn(Optional.of(retry));
        when(userRepository.findById(9L)).thenReturn(Optional.of(actor));
        when(salesOrderLineRepository.findByOrder_IdOrderByIdAsc(75L)).thenReturn(List.of(line(76L, 4)));
        when(deliveryRepository.findByOrder_IdOrderByIdAsc(75L)).thenReturn(List.of(failed, retry));
        when(salesOrderRepository.findById(75L)).thenReturn(Optional.of(order));

        service.update(83L, markDelivered(), 9L);

        assertThat(order.getState()).isEqualTo(OrderState.DELIVERED);
        verify(orderAllocationService).issueOutHeldForOrder(eq(order), eq(9L));
    }

    @Test
    void delivered_itemizedLessThanOrdered_marksOrderPartial_withoutIssuingStock() {
        SalesOrder order = order(77L, PaymentMethod.CASH, PaymentStatus.PAID, OrderState.TO_SHIP);
        Delivery delivery = delivery(84L, order, DeliveryState.GOING);
        delivery.setItems(List.of(new DeliveryItem(78L, 1)));
        when(deliveryRepository.findByIdForUpdate(84L)).thenReturn(Optional.of(delivery));
        when(userRepository.findById(9L)).thenReturn(Optional.of(actor));
        when(salesOrderLineRepository.findByOrder_IdOrderByIdAsc(77L)).thenReturn(List.of(line(78L, 3)));
        when(deliveryRepository.findByOrder_IdOrderByIdAsc(77L)).thenReturn(List.of(delivery));

        service.update(84L, markDelivered(), 9L);

        assertThat(order.getState()).isEqualTo(OrderState.PARTIAL);
        verify(orderAllocationService, never()).issueOutHeldForOrder(any(), any());
    }

    @Test
    void create_webOrder_noLotWithMinShelfLifeForScheduledDate_returns409() {
        SalesOrder order = order(97L, PaymentMethod.PAYOS, PaymentStatus.PAID, OrderState.TO_SHIP);
        order.setChannel(SaleChannel.WEB);
        when(salesOrderRepository.findByIdForUpdate(97L)).thenReturn(Optional.of(order));
        when(orderAllocationService.ensureHeldLotsMeetShelfLife(order, java.time.LocalDate.of(2026, 11, 20), 9L))
                .thenReturn(2);
        when(orderAllocationService.shelfLifeShortageMessage(2))
                .thenReturn("Thiếu 2 khay còn ≥15 ngày HSD — chưa thể giao");

        assertConflict(
                () -> service.create(
                        new DeliveryCreateRequest(
                                97L, "2026-11-20", "10:00-12:00", FulfillmentMethod.PICKUP, null, List.of(), null),
                        9L),
                "15 ngày HSD");
        verify(deliveryRepository, never()).save(any());
    }

    @Test
    void create_afterFailedWithReceiveBack_returns409() {
        SalesOrder order = order(90L, PaymentMethod.CASH, PaymentStatus.PAID, OrderState.TO_SHIP);
        Delivery failed = delivery(91L, order, DeliveryState.FAILED);
        SalesReturn receiveBack = new SalesReturn();
        setId(receiveBack, 92L);
        receiveBack.setDelivery(failed);
        receiveBack.setStatus(ReturnStatus.RECEIVED);

        when(salesOrderRepository.findByIdForUpdate(90L)).thenReturn(Optional.of(order));
        when(deliveryRepository.findByOrder_IdOrderByIdAsc(90L)).thenReturn(List.of(failed));
        when(salesReturnRepository.findByDelivery_IdAndStatusNot(91L, ReturnStatus.REJECTED))
                .thenReturn(List.of(receiveBack));

        assertConflict(
                () -> service.create(
                        new DeliveryCreateRequest(
                                90L, "2026-11-20", "10:00-12:00", FulfillmentMethod.PICKUP, null, List.of(), null),
                        9L),
                "đã nhận hàng về kho");
    }

    @Test
    void create_afterFailedWithoutReceiveBack_allowsRedelivery() {
        SalesOrder order = order(93L, PaymentMethod.CASH, PaymentStatus.PAID, OrderState.TO_SHIP);
        order.setFulfillmentMethod(FulfillmentMethod.PICKUP);
        Delivery failed = delivery(94L, order, DeliveryState.FAILED);
        SalesOrderLine orderLine = line(95L, 2);

        when(salesOrderRepository.findByIdForUpdate(93L)).thenReturn(Optional.of(order));
        when(deliveryRepository.findByOrder_IdOrderByIdAsc(93L)).thenReturn(List.of(failed));
        when(salesReturnRepository.findByDelivery_IdAndStatusNot(94L, ReturnStatus.REJECTED))
                .thenReturn(List.of());
        when(salesOrderLineRepository.findByOrder_IdOrderByIdAsc(93L)).thenReturn(List.of(orderLine));
        when(businessCodeService.nextDeliveryCode()).thenReturn("DL-2026-0099");
        when(deliveryRepository.save(any(Delivery.class))).thenAnswer(inv -> {
            Delivery d = inv.getArgument(0);
            setId(d, 96L);
            return d;
        });

        var result = service.create(
                new DeliveryCreateRequest(
                        93L, "2026-11-20", "10:00-12:00", FulfillmentMethod.PICKUP, null, List.of(), null),
                9L);

        assertThat(result.code()).isEqualTo("DL-2026-0099");
        assertThat(result.state()).isEqualTo(DeliveryState.READY);
        verify(deliveryRepository).save(any(Delivery.class));
    }

    @Test
    void create_farOrder_afterOneFailed_rejectsSecondAttempt() {
        SalesOrder order = order(110L, PaymentMethod.CASH, PaymentStatus.PAID, OrderState.TO_SHIP);
        order.setDistanceKm(new java.math.BigDecimal("149.10"));
        CustomerAddress address = attachAddress(order, 111L);
        address.setDistanceKm(new java.math.BigDecimal("149.10"));
        address.setInDeliveryRadius(false);
        when(customerAddressRepository.findById(111L)).thenReturn(Optional.of(address));
        Delivery failed = delivery(112L, order, DeliveryState.FAILED);

        when(salesOrderRepository.findByIdForUpdate(110L)).thenReturn(Optional.of(order));
        when(deliveryRepository.findByOrder_IdOrderByIdAsc(110L)).thenReturn(List.of(failed));
        when(salesReturnRepository.findByDelivery_IdAndStatusNot(112L, ReturnStatus.REJECTED))
                .thenReturn(List.of());

        assertConflict(
                () -> service.create(
                        new DeliveryCreateRequest(
                                110L,
                                "2026-11-20",
                                "10:00-12:00",
                                FulfillmentMethod.SHOP_DELIVERY,
                                111L,
                                List.of(),
                                null),
                        9L),
                "chỉ giao một lần");
    }

    @Test
    void create_nearOrder_afterOneFailed_allowsSecondAttempt() {
        SalesOrder order = order(120L, PaymentMethod.CASH, PaymentStatus.PAID, OrderState.TO_SHIP);
        order.setDistanceKm(new java.math.BigDecimal("5.00"));
        CustomerAddress address = attachAddress(order, 121L);
        when(customerAddressRepository.findById(121L)).thenReturn(Optional.of(address));
        Delivery failed = delivery(122L, order, DeliveryState.FAILED);
        SalesOrderLine orderLine = line(123L, 1);

        when(salesOrderRepository.findByIdForUpdate(120L)).thenReturn(Optional.of(order));
        when(deliveryRepository.findByOrder_IdOrderByIdAsc(120L)).thenReturn(List.of(failed));
        when(salesReturnRepository.findByDelivery_IdAndStatusNot(122L, ReturnStatus.REJECTED))
                .thenReturn(List.of());
        when(salesOrderLineRepository.findByOrder_IdOrderByIdAsc(120L)).thenReturn(List.of(orderLine));
        when(businessCodeService.nextDeliveryCode()).thenReturn("DL-2026-0120");
        when(deliveryRepository.save(any(Delivery.class))).thenAnswer(inv -> {
            Delivery d = inv.getArgument(0);
            setId(d, 124L);
            return d;
        });

        var result = service.create(
                new DeliveryCreateRequest(
                        120L,
                        "2026-11-20",
                        "10:00-12:00",
                        FulfillmentMethod.SHOP_DELIVERY,
                        121L,
                        List.of(),
                        null),
                9L);

        assertThat(result.code()).isEqualTo("DL-2026-0120");
        verify(deliveryRepository).save(any(Delivery.class));
    }

    @Test
    void create_nearOrder_afterTwoFailed_rejectsThirdAttempt() {
        SalesOrder order = order(130L, PaymentMethod.CASH, PaymentStatus.PAID, OrderState.TO_SHIP);
        order.setDistanceKm(new java.math.BigDecimal("8.00"));
        CustomerAddress address = attachAddress(order, 131L);
        when(customerAddressRepository.findById(131L)).thenReturn(Optional.of(address));
        Delivery failed1 = delivery(132L, order, DeliveryState.FAILED);
        Delivery failed2 = delivery(133L, order, DeliveryState.FAILED);

        when(salesOrderRepository.findByIdForUpdate(130L)).thenReturn(Optional.of(order));
        when(deliveryRepository.findByOrder_IdOrderByIdAsc(130L)).thenReturn(List.of(failed1, failed2));
        when(salesReturnRepository.findByDelivery_IdAndStatusNot(132L, ReturnStatus.REJECTED))
                .thenReturn(List.of());
        when(salesReturnRepository.findByDelivery_IdAndStatusNot(133L, ReturnStatus.REJECTED))
                .thenReturn(List.of());

        assertConflict(
                () -> service.create(
                        new DeliveryCreateRequest(
                                130L,
                                "2026-11-20",
                                "10:00-12:00",
                                FulfillmentMethod.SHOP_DELIVERY,
                                131L,
                                List.of(),
                                null),
                        9L),
                "tối đa 2 lần");
    }

    @Test
    void fail_shopDelivery_withoutReason_rejects() {
        SalesOrder order = order(100L, PaymentMethod.CASH, PaymentStatus.PAID, OrderState.TO_SHIP);
        Delivery delivery = delivery(101L, order, DeliveryState.GOING);
        when(deliveryRepository.findByIdForUpdate(101L)).thenReturn(Optional.of(delivery));
        when(userRepository.findById(9L)).thenReturn(Optional.of(actor));

        assertThatThrownBy(() -> service.update(101L, new DeliveryUpdateRequest(DeliveryState.FAILED, null), 9L))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("lý do");
    }

    @Test
    void fail_withReason_setsFailureReason() {
        SalesOrder order = order(102L, PaymentMethod.CASH, PaymentStatus.PAID, OrderState.TO_SHIP);
        Delivery delivery = delivery(103L, order, DeliveryState.GOING);
        when(deliveryRepository.findByIdForUpdate(103L)).thenReturn(Optional.of(delivery));
        when(userRepository.findById(9L)).thenReturn(Optional.of(actor));

        service.update(
                103L,
                new DeliveryUpdateRequest(
                        DeliveryState.FAILED,
                        null,
                        null,
                        null,
                        null,
                        DeliveryFailureReason.CUSTOMER_UNAVAILABLE,
                        null),
                9L);

        assertThat(delivery.getState()).isEqualTo(DeliveryState.FAILED);
        assertThat(delivery.getFailureReason()).isEqualTo(DeliveryFailureReason.CUSTOMER_UNAVAILABLE);
        assertThat(savedEvent().getDescription()).contains("Khách không nghe máy");
    }

    @Test
    void delivered_withActualCost_persistsCost() {
        SalesOrder order = order(104L, PaymentMethod.CASH, PaymentStatus.PAID, OrderState.TO_SHIP);
        Delivery delivery = delivery(105L, order, DeliveryState.GOING);
        delivery.setItems(List.of());
        when(deliveryRepository.findByIdForUpdate(105L)).thenReturn(Optional.of(delivery));
        when(userRepository.findById(9L)).thenReturn(Optional.of(actor));
        when(salesOrderLineRepository.findByOrder_IdOrderByIdAsc(104L)).thenReturn(List.of(line(106L, 1)));
        when(deliveryRepository.findByOrder_IdOrderByIdAsc(104L)).thenReturn(List.of(delivery));
        when(salesOrderRepository.findById(104L)).thenReturn(Optional.of(order));

        service.update(105L, markDelivered(new java.math.BigDecimal("25000")), 9L);

        assertThat(delivery.getActualCost()).isEqualByComparingTo("25000");
        assertThat(delivery.getProofImageUrls()).isEqualTo(SAMPLE_PROOF);
        assertThat(savedEventDescriptions()).anyMatch(s -> s.contains("25000"));
    }

    @Test
    void delivered_withoutProof_rejects() {
        SalesOrder order = order(107L, PaymentMethod.CASH, PaymentStatus.PAID, OrderState.TO_SHIP);
        Delivery delivery = delivery(108L, order, DeliveryState.GOING);
        when(deliveryRepository.findByIdForUpdate(108L)).thenReturn(Optional.of(delivery));
        when(userRepository.findById(9L)).thenReturn(Optional.of(actor));

        assertThatThrownBy(() -> service.update(108L, new DeliveryUpdateRequest(DeliveryState.DELIVERED, null), 9L))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("bằng chứng");
    }

    @Test
    void create_redelivery_afterCustomerFault_isFree() {
        SalesOrder order = order(110L, PaymentMethod.CASH, PaymentStatus.PAID, OrderState.TO_SHIP);
        CustomerAddress address = attachAddress(order, 210L);
        order.setSubtotal(new java.math.BigDecimal("200000.00"));
        order.setShippingFee(new java.math.BigDecimal("20000.00"));
        order.setTotal(new java.math.BigDecimal("220000.00"));
        order.setDistanceKm(new java.math.BigDecimal("5.00"));
        Delivery failed = delivery(111L, order, DeliveryState.FAILED);
        failed.setFailureReason(DeliveryFailureReason.CUSTOMER_UNAVAILABLE);
        SalesOrderLine orderLine = line(112L, 1);

        when(salesOrderRepository.findByIdForUpdate(110L)).thenReturn(Optional.of(order));
        when(deliveryRepository.findByOrder_IdOrderByIdAsc(110L)).thenReturn(List.of(failed));
        when(salesReturnRepository.findByDelivery_IdAndStatusNot(111L, ReturnStatus.REJECTED))
                .thenReturn(List.of());
        when(salesOrderLineRepository.findByOrder_IdOrderByIdAsc(110L)).thenReturn(List.of(orderLine));
        when(customerAddressRepository.findById(210L)).thenReturn(Optional.of(address));
        when(businessCodeService.nextDeliveryCode()).thenReturn("DL-RED-1");
        when(deliveryRepository.save(any(Delivery.class))).thenAnswer(inv -> {
            Delivery d = inv.getArgument(0);
            setId(d, 113L);
            return d;
        });

        var result = service.create(
                new DeliveryCreateRequest(
                        110L, "2026-11-20", "10:00-12:00", FulfillmentMethod.SHOP_DELIVERY, null, List.of(), null),
                9L);

        ArgumentCaptor<Delivery> captor = ArgumentCaptor.forClass(Delivery.class);
        verify(deliveryRepository).save(captor.capture());
        assertThat(captor.getValue().getRedeliveryFee()).isEqualByComparingTo("0");
        assertThat(order.getShippingFee()).isEqualByComparingTo("20000.00");
        assertThat(order.getTotal()).isEqualByComparingTo("220000.00");
        assertThat(result.code()).isEqualTo("DL-RED-1");
        verify(shippingFeeService, never()).quote(any(), org.mockito.ArgumentMatchers.anyBoolean(), any());
    }

    @Test
    void create_redelivery_afterShopFault_isFree() {
        SalesOrder order = order(120L, PaymentMethod.CASH, PaymentStatus.PAID, OrderState.TO_SHIP);
        CustomerAddress address = attachAddress(order, 220L);
        order.setSubtotal(new java.math.BigDecimal("200000.00"));
        order.setShippingFee(new java.math.BigDecimal("20000.00"));
        order.setTotal(new java.math.BigDecimal("220000.00"));
        Delivery failed = delivery(121L, order, DeliveryState.FAILED);
        failed.setFailureReason(DeliveryFailureReason.SHOP_FAULT);
        SalesOrderLine orderLine = line(122L, 1);

        when(salesOrderRepository.findByIdForUpdate(120L)).thenReturn(Optional.of(order));
        when(deliveryRepository.findByOrder_IdOrderByIdAsc(120L)).thenReturn(List.of(failed));
        when(salesReturnRepository.findByDelivery_IdAndStatusNot(121L, ReturnStatus.REJECTED))
                .thenReturn(List.of());
        when(salesOrderLineRepository.findByOrder_IdOrderByIdAsc(120L)).thenReturn(List.of(orderLine));
        when(customerAddressRepository.findById(220L)).thenReturn(Optional.of(address));
        when(businessCodeService.nextDeliveryCode()).thenReturn("DL-RED-2");
        when(deliveryRepository.save(any(Delivery.class))).thenAnswer(inv -> {
            Delivery d = inv.getArgument(0);
            setId(d, 123L);
            return d;
        });

        service.create(
                new DeliveryCreateRequest(
                        120L, "2026-11-20", "10:00-12:00", FulfillmentMethod.SHOP_DELIVERY, null, List.of(), null),
                9L);

        ArgumentCaptor<Delivery> captor = ArgumentCaptor.forClass(Delivery.class);
        verify(deliveryRepository).save(captor.capture());
        assertThat(captor.getValue().getRedeliveryFee()).isEqualByComparingTo("0");
        assertThat(order.getShippingFee()).isEqualByComparingTo("20000.00");
        verify(shippingFeeService, never()).quote(any(), org.mockito.ArgumentMatchers.anyBoolean(), any());
    }

    private CustomerAddress attachAddress(SalesOrder order, long addressId) {
        Customer customer = new Customer();
        setId(customer, 900L + addressId);
        order.setCustomer(customer);
        CustomerAddress address = new CustomerAddress();
        setId(address, addressId);
        address.setCustomer(customer);
        address.setInDeliveryRadius(true);
        address.setDistanceKm(new java.math.BigDecimal("5.00"));
        order.setShipAddress(address);
        return address;
    }

    private static SalesOrderLine line(long id, int qtyKhay) {
        SalesOrderLine line = new SalesOrderLine();
        setId(line, id);
        line.setQtyKhay(qtyKhay);
        return line;
    }

    private List<String> savedEventDescriptions() {
        ArgumentCaptor<OrderEvent> captor = ArgumentCaptor.forClass(OrderEvent.class);
        verify(orderEventRepository, atLeastOnce()).save(captor.capture());
        return captor.getAllValues().stream().map(OrderEvent::getDescription).toList();
    }

    private OrderEvent savedEvent() {
        ArgumentCaptor<OrderEvent> captor = ArgumentCaptor.forClass(OrderEvent.class);
        verify(orderEventRepository).save(captor.capture());
        return captor.getValue();
    }

    private static void assertConflict(ThrowingCallable call, String messagePart) {
        assertThatThrownBy(call)
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(api.getMessage()).contains(messagePart);
                });
    }

    private SalesOrder order(long id, PaymentMethod method, PaymentStatus pay, OrderState state) {
        SalesOrder order = new SalesOrder();
        setId(order, id);
        order.setCode("SO-" + id);
        order.setPaymentMethod(method);
        order.setPaymentStatus(pay);
        order.setFulfillmentMethod(FulfillmentMethod.SHOP_DELIVERY);
        order.setState(state);
        order.setAllocationStatus(AllocationStatus.FULL);
        return order;
    }

    private Delivery delivery(long id, SalesOrder order, DeliveryState state) {
        Delivery d = new Delivery();
        setId(d, id);
        d.setCode("GH-" + id);
        d.setOrder(order);
        d.setLegLabel("Đợt 1");
        d.setState(state);
        d.setFulfillmentMethod(FulfillmentMethod.SHOP_DELIVERY);
        d.setItems(List.of(new DeliveryItem(40L, 1)));
        return d;
    }

    private static final List<String> SAMPLE_PROOF =
            List.of("https://res.cloudinary.com/demo/image/upload/v1/delivery-proof.jpg");

    private static DeliveryUpdateRequest markDelivered() {
        return markDelivered(null);
    }

    private static DeliveryUpdateRequest markDelivered(java.math.BigDecimal actualCost) {
        return new DeliveryUpdateRequest(
                DeliveryState.DELIVERED, null, null, null, actualCost, null, SAMPLE_PROOF);
    }

    private static void setId(Object entity, Long id) {
        try {
            var field = entity.getClass().getDeclaredField("id");
            field.setAccessible(true);
            field.set(entity, id);
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
