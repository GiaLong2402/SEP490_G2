package com.hbsisms.feature.sales;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.hbsisms.common.exception.ApiException;
import com.hbsisms.feature.approval.ApprovalTask;
import com.hbsisms.feature.approval.ApprovalTaskRepository;
import com.hbsisms.feature.catalog.Product;
import com.hbsisms.feature.catalog.ProductVariant;
import com.hbsisms.feature.catalog.ProductVariantRepository;
import com.hbsisms.feature.customer.Customer;
import com.hbsisms.feature.customer.CustomerAddressRepository;
import com.hbsisms.feature.customer.CustomerAddressService;
import com.hbsisms.feature.customer.CustomerRepository;
import com.hbsisms.feature.customer.CustomerType;
import com.hbsisms.feature.customer.pricing.PricingService;
import com.hbsisms.feature.customer.pricing.dto.PricedLineResponse;
import com.hbsisms.feature.customer.pricing.dto.PricingLineInput;
import com.hbsisms.feature.customer.pricing.dto.PricingRequest;
import com.hbsisms.feature.customer.pricing.dto.PricingResultResponse;
import com.hbsisms.feature.payment.payos.PayosLinkCanceller;
import com.hbsisms.feature.payment.CustomerDebtLedgerRepository;
import com.hbsisms.feature.payment.PayTxnStatus;
import com.hbsisms.feature.payment.Payment;
import com.hbsisms.feature.payment.PaymentMethod;
import com.hbsisms.feature.payment.PaymentRepository;
import com.hbsisms.feature.payment.PaymentStatus;
import com.hbsisms.feature.sales.dto.OrderDetailResponse;
import com.hbsisms.feature.sales.dto.OrderInputRequest;
import com.hbsisms.feature.sales.dto.OrderListItemResponse;
import com.hbsisms.feature.system.AppConfigService;
import com.hbsisms.feature.system.AuditLogService;
import com.hbsisms.feature.system.BusinessCodeService;
import com.hbsisms.feature.system.NotificationService;
import com.hbsisms.feature.user.AppUser;
import com.hbsisms.feature.user.UserRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

@ExtendWith(MockitoExtension.class)
class SalesOrderServiceTest {

    @Mock
    private SalesOrderRepository salesOrderRepository;
    @Mock
    private OrderEventRepository orderEventRepository;
    @Mock
    private DeliveryRepository deliveryRepository;
    @Mock
    private PaymentRepository paymentRepository;
    @Mock
    private CustomerRepository customerRepository;
    @Mock
    private CustomerAddressRepository customerAddressRepository;
    @Mock
    private CustomerAddressService customerAddressService;
    @Mock
    private ProductVariantRepository productVariantRepository;
    @Mock
    private UserRepository userRepository;
    @Mock
    private ApprovalTaskRepository approvalTaskRepository;
    @Mock
    private CustomerDebtLedgerRepository customerDebtLedgerRepository;
    @Mock
    private QuoteRepository quoteRepository;
    @Mock
    private PricingService pricingService;
    @Mock
    private ShippingFeeService shippingFeeService;
    @Mock
    private AuditLogService auditLogService;
    @Mock
    private OrderAllocationService orderAllocationService;
    @Mock
    private PayosLinkCanceller payosLinkCanceller;
    @Mock
    private com.hbsisms.feature.payment.payos.PayosLinkService payosLinkService;
    @Mock
    private BusinessCodeService businessCodeService;
    @Mock
    private AppConfigService appConfigService;
    @Mock
    private OrderDetailAssembler orderDetailAssembler;
    @Mock
    private NotificationService notificationService;

    private SalesOrderService service;
    private final Clock clock = Clock.fixed(Instant.parse("2026-11-09T10:00:00Z"), ZoneOffset.UTC);
    private final AtomicLong ids = new AtomicLong(100);

    private Customer retailCustomer;
    private ProductVariant variant;
    private AppUser actor;

    @BeforeEach
    void setUp() {
        service = new SalesOrderService(
                salesOrderRepository,
                orderEventRepository,
                deliveryRepository,
                paymentRepository,
                customerRepository,
                customerAddressRepository,
                customerAddressService,
                productVariantRepository,
                userRepository,
                approvalTaskRepository,
                customerDebtLedgerRepository,
                quoteRepository,
                pricingService,
                shippingFeeService,
                auditLogService,
                orderAllocationService,
                payosLinkCanceller,
                payosLinkService,
                businessCodeService,
                appConfigService,
                new DepositPolicy(appConfigService),
                orderDetailAssembler,
                notificationService,
                clock);
        lenient()
                .when(orderDetailAssembler.assemble(any(SalesOrder.class)))
                .thenAnswer(inv -> stubDetail(inv.getArgument(0)));

        lenient().when(businessCodeService.nextSalesOrderCode()).thenReturn("SO-2026-0001");
        lenient().when(appConfigService.orderDiscountApprovePct()).thenReturn(5);
        lenient().when(appConfigService.paymentHoldMinutes()).thenReturn(15);
        lenient()
                .when(payosLinkService.createForCheckout(any(), any(), any()))
                .thenAnswer(inv -> {
                    Payment payment = new Payment();
                    payment.setMethod(PaymentMethod.PAYOS);
                    payment.setStatus(PayTxnStatus.PENDING);
                    payment.setAmount(new BigDecimal("100000.00"));
                    payment.setPayosOrderCode(42L);
                    payment.setCheckoutUrl("https://pay.example/qr");
                    return payment;
                });
        var defaultQuote = new com.hbsisms.feature.sales.dto.ShippingQuoteResponse(
                new BigDecimal("5.00"),
                true,
                true,
                true,
                null,
                new BigDecimal("20000.00"),
                new BigDecimal("20000.00"),
                false,
                BigDecimal.ZERO.setScale(2),
                ShippingFeePayer.CUSTOMER,
                null,
                DeliveryFeeHandler.SHOP,
                false,
                false);
        lenient()
                .when(shippingFeeService.quote(any(), org.mockito.ArgumentMatchers.anyBoolean(), any()))
                .thenReturn(defaultQuote);
        lenient()
                .when(shippingFeeService.quoteForPoint(any(), any(), any(), any()))
                .thenReturn(defaultQuote);

        retailCustomer = new Customer();
        setId(retailCustomer, 1L);
        retailCustomer.setCode("KH-001");
        retailCustomer.setName("An");
        retailCustomer.setCustomerType(CustomerType.B2C);
        retailCustomer.setActive(true);
        retailCustomer.setCreditLimit(BigDecimal.ZERO);
        retailCustomer.setCurrentDebt(BigDecimal.ZERO);
        retailCustomer.setNetDays((short) 0);

        Product product = new Product();
        product.setName("Tôm");
        variant = new ProductVariant();
        setId(variant, 10L);
        variant.setSku("TOM-1");
        variant.setPackLabel("Khay 0,5kg");
        variant.setProduct(product);
        variant.setListPrice(new BigDecimal("100000"));

        actor = new AppUser();
        setId(actor, 9L);
        actor.setFullName("NV Ban");
    }

    @Test
    void sendShippingQuote_setsFeeAndHoldUntilQuoteExpiry() {
        SalesOrder order = new SalesOrder();
        setId(order, 77L);
        order.setCode("SO-BUS-77");
        order.setState(OrderState.AWAITING_SHIPPING_QUOTE);
        order.setPaymentStatus(PaymentStatus.UNPAID);
        order.setDeliveryHandler(DeliveryFeeHandler.BUS);
        order.setSubtotal(new BigDecimal("300000.00"));
        SalesOrderLine line = new SalesOrderLine();
        line.setQty(2);
        line.setQtyKhay(2);
        order.addLine(line);

        when(salesOrderRepository.findWithDetailsById(77L)).thenReturn(Optional.of(order));
        when(userRepository.findById(9L)).thenReturn(Optional.of(actor));
        when(orderAllocationService.netHeldByLot(77L)).thenReturn(java.util.Map.of());
        when(appConfigService.busQuoteHours()).thenReturn(6);

        OrderDetailResponse response = service.sendShippingQuote(77L, new BigDecimal("45000"), 9L);

        Instant expiresAt = Instant.parse("2026-11-09T16:00:00Z");
        assertThat(order.getShippingFee()).isEqualByComparingTo("45000.00");
        assertThat(order.getTotal()).isEqualByComparingTo("345000.00");
        assertThat(order.getState()).isEqualTo(OrderState.SHIPPING_QUOTED);
        assertThat(order.getHoldExpiresAt()).isEqualTo(expiresAt);
        assertThat(order.getShippingQuoteExpiresAt()).isEqualTo(expiresAt);
        assertThat(response.state()).isEqualTo(OrderState.SHIPPING_QUOTED);
        verify(orderAllocationService).holdForOrder(order, 9L);
        verify(salesOrderRepository).save(order);
    }

    @Test
    void create_persistsAndConfirmsWhenWithinLimit() {
        when(customerRepository.findById(1L)).thenReturn(Optional.of(retailCustomer));
        when(userRepository.findById(9L)).thenReturn(Optional.of(actor));
        when(pricingService.resolve(any(PricingRequest.class))).thenReturn(priced(false));
        when(productVariantRepository.findById(10L)).thenReturn(Optional.of(variant));
        when(salesOrderRepository.save(any(SalesOrder.class))).thenAnswer(inv -> {
            SalesOrder o = inv.getArgument(0);
            if (o.getId() == null) {
                setId(o, ids.incrementAndGet());
            }
            return o;
        });
        when(orderAllocationService.holdForOrder(any(), eq(9L), eq(false))).thenAnswer(inv -> {
            SalesOrder o = inv.getArgument(0);
            o.setAllocationStatus(AllocationStatus.FULL);
            return 1;
        });
        when(salesOrderRepository.findWithDetailsById(anyLong())).thenAnswer(inv -> {
            SalesOrder o = new SalesOrder();
            setId(o, inv.getArgument(0));
            o.setCode("SO-2026-0001");
            o.setCustomer(retailCustomer);
            o.setOrderType(OrderType.RETAIL);
            o.setChannel(SaleChannel.PHONE);
            o.setPaymentMethod(PaymentMethod.CASH);
            o.setPaymentStatus(PaymentStatus.UNPAID);
            o.setAllocationStatus(AllocationStatus.FULL);
            o.setFulfillmentMethod(FulfillmentMethod.PICKUP);
            o.setState(OrderState.CONFIRMED);
            o.setSubtotal(new BigDecimal("100000.00"));
            o.setDiscountTotal(BigDecimal.ZERO.setScale(2));
            o.setShippingFee(BigDecimal.ZERO.setScale(2));
            o.setTotal(new BigDecimal("100000.00"));
            o.setOverLimit(false);
            o.setOverLimitAmount(BigDecimal.ZERO.setScale(2));
            o.setPlacedAt(Instant.now(clock));
            o.setPlacedBy(actor);
            return Optional.of(o);
        });

        var detail = service.create(input(1L, PaymentMethod.CASH), 9L);

        assertThat(detail.state()).isEqualTo(OrderState.CONFIRMED);
        verify(orderAllocationService).holdForOrder(any(SalesOrder.class), eq(9L), eq(false));
        verify(payosLinkService, never()).createForCheckout(any(), any(), any());
        verify(auditLogService).record(eq(9L), eq("create"), eq("sales_order"), anyLong(), any());
        verify(approvalTaskRepository, never()).save(any());
        verify(notificationService, never()).notifyUser(any(), any(), any(), any(), any());
    }

    @Test
    void create_bankTransferPhone_createsPayosQrAndStaysPending() {
        when(customerRepository.findById(1L)).thenReturn(Optional.of(retailCustomer));
        when(userRepository.findById(9L)).thenReturn(Optional.of(actor));
        when(pricingService.resolve(any(PricingRequest.class))).thenReturn(priced(false));
        when(productVariantRepository.findById(10L)).thenReturn(Optional.of(variant));
        when(salesOrderRepository.save(any(SalesOrder.class))).thenAnswer(inv -> {
            SalesOrder o = inv.getArgument(0);
            if (o.getId() == null) {
                setId(o, ids.incrementAndGet());
            }
            return o;
        });
        when(orderAllocationService.holdForOrder(any(), eq(9L), eq(false))).thenAnswer(inv -> {
            SalesOrder o = inv.getArgument(0);
            o.setAllocationStatus(AllocationStatus.FULL);
            o.setHoldExpiresAt(Instant.parse("2026-11-09T10:15:00Z"));
            o.setPaymentMethod(PaymentMethod.PAYOS);
            o.setPaymentStatus(PaymentStatus.WAITING);
            o.setState(OrderState.PENDING);
            return 1;
        });
        when(salesOrderRepository.findWithDetailsById(anyLong())).thenAnswer(inv -> {
            SalesOrder o = new SalesOrder();
            setId(o, inv.getArgument(0));
            o.setCode("SO-2026-0001");
            o.setCustomer(retailCustomer);
            o.setOrderType(OrderType.RETAIL);
            o.setChannel(SaleChannel.PHONE);
            o.setPaymentMethod(PaymentMethod.PAYOS);
            o.setPaymentStatus(PaymentStatus.WAITING);
            o.setAllocationStatus(AllocationStatus.FULL);
            o.setFulfillmentMethod(FulfillmentMethod.PICKUP);
            o.setState(OrderState.PENDING);
            o.setHoldExpiresAt(Instant.parse("2026-11-09T10:15:00Z"));
            o.setSubtotal(new BigDecimal("100000.00"));
            o.setDiscountTotal(BigDecimal.ZERO.setScale(2));
            o.setShippingFee(BigDecimal.ZERO.setScale(2));
            o.setTotal(new BigDecimal("100000.00"));
            o.setOverLimit(false);
            o.setOverLimitAmount(BigDecimal.ZERO.setScale(2));
            o.setPlacedAt(Instant.now(clock));
            o.setPlacedBy(actor);
            return Optional.of(o);
        });

        var detail = service.create(input(1L, PaymentMethod.BANK_TRANSFER), 9L);

        assertThat(detail.state()).isEqualTo(OrderState.PENDING);
        assertThat(detail.paymentMethod()).isEqualTo(PaymentMethod.PAYOS);
        assertThat(detail.paymentStatus()).isEqualTo(PaymentStatus.WAITING);
        assertThat(detail.holdExpiresAt()).isEqualTo(Instant.parse("2026-11-09T10:15:00Z"));
        verify(payosLinkService).createForCheckout(any(SalesOrder.class), eq(retailCustomer), any());
    }

    @Test
    void create_notifiesPortalCustomerWhenStaffCreatesOnBehalf() {
        AppUser portalUser = new AppUser();
        setId(portalUser, 40L);
        portalUser.setActive(true);
        retailCustomer.setAccountUser(portalUser);

        when(customerRepository.findById(1L)).thenReturn(Optional.of(retailCustomer));
        when(customerRepository.findWithAccountById(1L)).thenReturn(Optional.of(retailCustomer));
        when(userRepository.findById(9L)).thenReturn(Optional.of(actor));
        when(pricingService.resolve(any(PricingRequest.class))).thenReturn(priced(false));
        when(productVariantRepository.findById(10L)).thenReturn(Optional.of(variant));
        when(salesOrderRepository.save(any(SalesOrder.class))).thenAnswer(inv -> {
            SalesOrder o = inv.getArgument(0);
            if (o.getId() == null) {
                setId(o, ids.incrementAndGet());
            }
            return o;
        });
        when(orderAllocationService.holdForOrder(any(), eq(9L), eq(false))).thenAnswer(inv -> {
            SalesOrder o = inv.getArgument(0);
            o.setAllocationStatus(AllocationStatus.FULL);
            return 1;
        });
        when(salesOrderRepository.findWithDetailsById(anyLong())).thenAnswer(inv -> {
            SalesOrder o = new SalesOrder();
            setId(o, inv.getArgument(0));
            o.setCode("SO-2026-0001");
            o.setCustomer(retailCustomer);
            o.setOrderType(OrderType.RETAIL);
            o.setChannel(SaleChannel.PHONE);
            o.setPaymentMethod(PaymentMethod.CASH);
            o.setPaymentStatus(PaymentStatus.UNPAID);
            o.setAllocationStatus(AllocationStatus.FULL);
            o.setFulfillmentMethod(FulfillmentMethod.PICKUP);
            o.setState(OrderState.CONFIRMED);
            o.setSubtotal(new BigDecimal("100000.00"));
            o.setDiscountTotal(BigDecimal.ZERO.setScale(2));
            o.setShippingFee(BigDecimal.ZERO.setScale(2));
            o.setTotal(new BigDecimal("100000.00"));
            o.setOverLimit(false);
            o.setOverLimitAmount(BigDecimal.ZERO.setScale(2));
            o.setPlacedAt(Instant.now(clock));
            o.setPlacedBy(actor);
            return Optional.of(o);
        });

        service.create(input(1L, PaymentMethod.CASH), 9L);

        verify(notificationService).notifyUser(
                eq(portalUser),
                eq("order-confirmed"),
                eq("Đơn hàng mới được tạo giúp bạn"),
                org.mockito.ArgumentMatchers.contains("SO-2026-0001"),
                eq("/don-hang/SO-2026-0001"));
    }

    @Test
    void create_skipsNotifyWhenCustomerPlacesThemselves() {
        AppUser portalUser = new AppUser();
        setId(portalUser, 9L);
        portalUser.setActive(true);
        portalUser.setFullName("Khach Portal");
        retailCustomer.setAccountUser(portalUser);

        when(customerRepository.findById(1L)).thenReturn(Optional.of(retailCustomer));
        when(customerRepository.findWithAccountById(1L)).thenReturn(Optional.of(retailCustomer));
        when(userRepository.findById(9L)).thenReturn(Optional.of(portalUser));
        when(pricingService.resolve(any(PricingRequest.class))).thenReturn(priced(false));
        when(productVariantRepository.findById(10L)).thenReturn(Optional.of(variant));
        when(salesOrderRepository.save(any(SalesOrder.class))).thenAnswer(inv -> {
            SalesOrder o = inv.getArgument(0);
            if (o.getId() == null) {
                setId(o, ids.incrementAndGet());
            }
            return o;
        });
        when(orderAllocationService.holdForOrder(any(), eq(9L), eq(false))).thenAnswer(inv -> {
            SalesOrder o = inv.getArgument(0);
            o.setAllocationStatus(AllocationStatus.FULL);
            return 1;
        });
        when(salesOrderRepository.findWithDetailsById(anyLong())).thenAnswer(inv -> {
            SalesOrder o = new SalesOrder();
            setId(o, inv.getArgument(0));
            o.setCode("SO-2026-0001");
            o.setCustomer(retailCustomer);
            o.setOrderType(OrderType.RETAIL);
            o.setChannel(SaleChannel.PHONE);
            o.setPaymentMethod(PaymentMethod.CASH);
            o.setPaymentStatus(PaymentStatus.UNPAID);
            o.setAllocationStatus(AllocationStatus.FULL);
            o.setFulfillmentMethod(FulfillmentMethod.PICKUP);
            o.setState(OrderState.CONFIRMED);
            o.setSubtotal(new BigDecimal("100000.00"));
            o.setDiscountTotal(BigDecimal.ZERO.setScale(2));
            o.setShippingFee(BigDecimal.ZERO.setScale(2));
            o.setTotal(new BigDecimal("100000.00"));
            o.setOverLimit(false);
            o.setOverLimitAmount(BigDecimal.ZERO.setScale(2));
            o.setPlacedAt(Instant.now(clock));
            o.setPlacedBy(portalUser);
            return Optional.of(o);
        });

        service.create(input(1L, PaymentMethod.CASH), 9L);

        verify(notificationService, never()).notifyUser(any(), any(), any(), any(), any());
    }

    @Test
    void create_lockedCustomer_returns409() {
        retailCustomer.setActive(false);
        when(customerRepository.findById(1L)).thenReturn(Optional.of(retailCustomer));

        assertThatThrownBy(() -> service.create(input(1L, PaymentMethod.CASH), 9L))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(api.getMessage()).contains("khóa");
                });
    }

    @Test
    void create_rejectsCreditNet() {
        assertThatThrownBy(() -> service.create(input(1L, PaymentMethod.CREDIT_NET), 9L))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(api.getMessage()).contains("Không bán nợ");
                });
        verify(customerRepository, never()).findById(any());
    }

    @Test
    void create_rejectsStaffDiscount() {
        OrderInputRequest base = input(1L, PaymentMethod.CASH);
        OrderInputRequest withDiscount = new OrderInputRequest(
                base.customerId(),
                base.customerName(),
                base.phone(),
                base.orderType(),
                base.channel(),
                base.paymentMethod(),
                base.fulfillmentMethod(),
                base.shipAddressId(),
                base.shipAddress(),
                base.shippingFee(),
                null,
                new BigDecimal("10000"),
                base.voucherCode(),
                base.note(),
                base.lines());

        assertThatThrownBy(() -> service.create(withDiscount, 9L))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("chiết khấu");
        verify(salesOrderRepository, never()).save(any());
    }

    @Test
    void create_emptyLines_returns400() {
        OrderInputRequest request = withLines(input(1L, PaymentMethod.CASH), List.of());

        assertBadRequest(() -> service.create(request, 9L), "Đơn phải có ít nhất một dòng hàng");
        verify(customerRepository, never()).findById(any());
        verify(salesOrderRepository, never()).save(any());
    }

    @Test
    void create_nullLines_returns400() {
        OrderInputRequest request = withLines(input(1L, PaymentMethod.CASH), null);

        assertBadRequest(() -> service.create(request, 9L), "Đơn phải có ít nhất một dòng hàng");
        verify(salesOrderRepository, never()).save(any());
    }

    @Test
    void create_customerNotFound_returns400() {
        when(customerRepository.findById(999L)).thenReturn(Optional.empty());

        assertBadRequest(() -> service.create(input(999L, PaymentMethod.CASH), 9L), "Vui lòng chọn khách hàng");
        verify(pricingService, never()).resolve(any());
        verify(salesOrderRepository, never()).save(any());
    }

    @Test
    void create_variantMissing_returns400() {
        when(customerRepository.findById(1L)).thenReturn(Optional.of(retailCustomer));
        when(userRepository.findById(9L)).thenReturn(Optional.of(actor));
        when(pricingService.resolve(any(PricingRequest.class))).thenReturn(pricedForVariant(999L));
        when(productVariantRepository.findById(999L)).thenReturn(Optional.empty());

        assertBadRequest(() -> service.create(input(1L, PaymentMethod.CASH), 9L), "Quy cách không tồn tại");
        verify(salesOrderRepository, never()).save(any());
        verify(orderAllocationService, never()).holdForOrder(any(), any(), anyBoolean());
    }

    @Test
    void create_walkInMissingPhone_returns400() {
        OrderInputRequest request = withPhone(walkInInput("Anh Minh"), null);

        assertBadRequest(() -> service.create(request, 9L), "Số điện thoại khách là bắt buộc");
        verify(customerRepository, never()).save(any());
        verify(salesOrderRepository, never()).save(any());
    }

    @Test
    void create_walkInInvalidPhone_returns400() {
        OrderInputRequest request = withPhone(walkInInput("Anh Minh"), "12345");

        assertBadRequest(() -> service.create(request, 9L), "Số điện thoại không hợp lệ");
        verify(customerRepository, never()).save(any());
        verify(salesOrderRepository, never()).save(any());
    }

    @Test
    void create_walkIn_withoutCustomerId() {
        when(customerRepository.findFirstByPhoneAndAccountUserIsNullOrderByIdAsc("0912345678"))
                .thenReturn(Optional.empty());
        when(customerRepository.findFirstByPhoneOrderByIdAsc("0912345678")).thenReturn(Optional.empty());
        when(customerRepository.findCodesByPrefix("KH-")).thenReturn(List.of());
        when(customerRepository.save(any(Customer.class))).thenAnswer(inv -> {
            Customer c = inv.getArgument(0);
            if (c.getId() == null) {
                setId(c, ids.incrementAndGet());
            }
            return c;
        });
        when(userRepository.findById(9L)).thenReturn(Optional.of(actor));
        when(pricingService.resolve(any(PricingRequest.class))).thenReturn(priced(false));
        when(productVariantRepository.findById(10L)).thenReturn(Optional.of(variant));
        when(salesOrderRepository.save(any(SalesOrder.class))).thenAnswer(inv -> {
            SalesOrder o = inv.getArgument(0);
            if (o.getId() == null) {
                setId(o, ids.incrementAndGet());
            }
            return o;
        });
        when(orderAllocationService.holdForOrder(any(), eq(9L), eq(false))).thenAnswer(inv -> {
            SalesOrder o = inv.getArgument(0);
            o.setAllocationStatus(AllocationStatus.FULL);
            assertThat(o.getCustomer()).isNotNull();
            assertThat(o.getCustomer().getPhone()).isEqualTo("0912345678");
            assertThat(o.getCustomerName()).isEqualTo("Anh Minh");
            return 1;
        });
        when(salesOrderRepository.findWithDetailsById(anyLong())).thenAnswer(inv -> {
            SalesOrder o = baseOrder(inv.getArgument(0), OrderState.CONFIRMED, PaymentStatus.UNPAID, AllocationStatus.FULL);
            Customer walkIn = new Customer();
            setId(walkIn, 55L);
            walkIn.setName("Anh Minh");
            walkIn.setPhone("0912345678");
            walkIn.setCustomerType(CustomerType.B2C);
            walkIn.setActive(true);
            o.setCustomer(walkIn);
            o.setCustomerName("Anh Minh");
            o.setPlacedBy(actor);
            return Optional.of(o);
        });

        var detail = service.create(walkInInput("Anh Minh"), 9L);

        assertThat(detail.state()).isEqualTo(OrderState.CONFIRMED);
        assertThat(detail.customerName()).isEqualTo("Anh Minh");
        verify(customerRepository).save(any(Customer.class));
        verify(customerRepository, never()).findById(any());
    }

    @Test
    void createFromRequest_allowsOutstandingHold() {
        when(customerRepository.findById(1L)).thenReturn(Optional.of(retailCustomer));
        when(userRepository.findById(9L)).thenReturn(Optional.of(actor));
        when(pricingService.resolve(any(PricingRequest.class))).thenReturn(priced(false));
        when(productVariantRepository.findById(10L)).thenReturn(Optional.of(variant));
        when(salesOrderRepository.save(any(SalesOrder.class))).thenAnswer(inv -> {
            SalesOrder o = inv.getArgument(0);
            if (o.getId() == null) {
                setId(o, ids.incrementAndGet());
            }
            return o;
        });
        when(orderAllocationService.holdForOrder(any(), eq(9L), eq(true))).thenAnswer(inv -> {
            SalesOrder o = inv.getArgument(0);
            o.setAllocationStatus(AllocationStatus.HELD);
            return 1;
        });
        when(salesOrderRepository.findWithDetailsById(anyLong())).thenAnswer(inv -> {
            SalesOrder o = baseOrder(inv.getArgument(0), OrderState.CONFIRMED, PaymentStatus.UNPAID, AllocationStatus.HELD);
            o.setPlacedBy(actor);
            return Optional.of(o);
        });

        service.createFromRequest(input(1L, PaymentMethod.CASH), 9L);

        verify(orderAllocationService).holdForOrder(any(SalesOrder.class), eq(9L), eq(true));
    }

    @Test
    void createFromRequest_whenShortStock_skipsAssertAndAllowsOutstanding() {
        when(customerRepository.findById(1L)).thenReturn(Optional.of(retailCustomer));
        when(userRepository.findById(9L)).thenReturn(Optional.of(actor));
        // Cần 8 khay, chỉ còn 5 — create thường sẽ 409; từ YC khả thi phải qua được.
        when(pricingService.resolve(any(PricingRequest.class))).thenReturn(new PricingResultResponse(
                List.of(new PricedLineResponse(
                        10L,
                        SellUnit.PACK,
                        8,
                        8,
                        new BigDecimal("100000.00"),
                        PriceBasis.LIST,
                        new BigDecimal("800000.00"),
                        5L,
                        3L)),
                new BigDecimal("800000.00"),
                new BigDecimal("800000.00"),
                false,
                BigDecimal.ZERO.setScale(2)));
        when(productVariantRepository.findById(10L)).thenReturn(Optional.of(variant));
        when(salesOrderRepository.save(any(SalesOrder.class))).thenAnswer(inv -> {
            SalesOrder o = inv.getArgument(0);
            if (o.getId() == null) {
                setId(o, ids.incrementAndGet());
            }
            return o;
        });
        when(orderAllocationService.holdForOrder(any(), eq(9L), eq(true))).thenAnswer(inv -> {
            SalesOrder o = inv.getArgument(0);
            o.setAllocationStatus(AllocationStatus.HELD);
            o.getLines().forEach(line -> line.setOutstandingQty(3));
            return 5;
        });
        when(salesOrderRepository.findWithDetailsById(anyLong())).thenAnswer(inv -> {
            SalesOrder o = baseOrder(inv.getArgument(0), OrderState.CONFIRMED, PaymentStatus.UNPAID, AllocationStatus.HELD);
            o.setPlacedBy(actor);
            return Optional.of(o);
        });

        OrderInputRequest shortRequest = new OrderInputRequest(
                1L,
                null,
                null,
                OrderType.RETAIL,
                SaleChannel.PHONE,
                PaymentMethod.CASH,
                FulfillmentMethod.PICKUP,
                null,
                null,
                BigDecimal.ZERO,
                null,
                BigDecimal.ZERO,
                null,
                null,
                List.of(new PricingLineInput(10L, SellUnit.PACK, 8, null)));

        var detail = service.createFromRequest(shortRequest, 9L);

        assertThat(detail.state()).isEqualTo(OrderState.CONFIRMED);
        verify(orderAllocationService).holdForOrder(any(SalesOrder.class), eq(9L), eq(true));
        verify(salesOrderRepository, org.mockito.Mockito.atLeastOnce()).save(any(SalesOrder.class));
    }

    @Test
    void create_staffDiscount_stillRejected() {
        // Chiết khấu trên đơn Sales đã bị tắt — giữ assert để tránh hồi quy.
        OrderInputRequest request = new OrderInputRequest(
                1L,
                null,
                null,
                OrderType.RETAIL,
                SaleChannel.PHONE,
                PaymentMethod.CASH,
                FulfillmentMethod.PICKUP,
                null,
                null,
                BigDecimal.ZERO,
                null,
                new BigDecimal("10000.00"),
                null,
                null,
                List.of(new PricingLineInput(10L, SellUnit.PACK, 1, null)));

        assertThatThrownBy(() -> service.create(request, 9L))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("chiết khấu");
        verify(salesOrderRepository, never()).save(any());
    }

    @Test
    void transition_invalidTarget_returns409() {
        SalesOrder order = baseOrder(7L, OrderState.PENDING, PaymentStatus.UNPAID, AllocationStatus.NONE);
        when(salesOrderRepository.findWithDetailsById(7L)).thenReturn(Optional.of(order));
        when(userRepository.findById(9L)).thenReturn(Optional.of(actor));

        assertThatThrownBy(() -> service.transition(7L, OrderState.TO_SHIP, 9L))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getStatus())
                .isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    void transition_preparingWhenUnpaid_returns409() {
        SalesOrder order = baseOrder(8L, OrderState.CONFIRMED, PaymentStatus.UNPAID, AllocationStatus.FULL);
        when(salesOrderRepository.findWithDetailsById(8L)).thenReturn(Optional.of(order));
        when(userRepository.findById(9L)).thenReturn(Optional.of(actor));

        assertThatThrownBy(() -> service.transition(8L, OrderState.PREPARING, 9L))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(api.getMessage()).contains("thanh toán");
                });
    }

    @Test
    void transition_preparingWhenDebt_returns409() {
        SalesOrder order = baseOrder(12L, OrderState.CONFIRMED, PaymentStatus.DEBT, AllocationStatus.FULL);
        when(salesOrderRepository.findWithDetailsById(12L)).thenReturn(Optional.of(order));
        when(userRepository.findById(9L)).thenReturn(Optional.of(actor));

        assertThatThrownBy(() -> service.transition(12L, OrderState.PREPARING, 9L))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(api.getMessage()).contains("thanh toán đủ");
                });
    }

    @Test
    void transition_preparingWhenNotFullyAllocated_returns409() {
        SalesOrder order = baseOrder(13L, OrderState.CONFIRMED, PaymentStatus.PAID, AllocationStatus.HELD);
        when(salesOrderRepository.findWithDetailsById(13L)).thenReturn(Optional.of(order));
        when(userRepository.findById(9L)).thenReturn(Optional.of(actor));

        assertThatThrownBy(() -> service.transition(13L, OrderState.PREPARING, 9L))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(api.getMessage()).contains("phân bổ đủ");
                });
    }

    @Test
    void transition_preparingWhenPaidAndFull_succeeds() {
        SalesOrder order = baseOrder(14L, OrderState.CONFIRMED, PaymentStatus.PAID, AllocationStatus.FULL);
        when(salesOrderRepository.findWithDetailsById(14L)).thenReturn(Optional.of(order));
        when(userRepository.findById(9L)).thenReturn(Optional.of(actor));

        service.transition(14L, OrderState.PREPARING, 9L);

        assertThat(order.getState()).isEqualTo(OrderState.PREPARING);
        verify(orderEventRepository).save(any(OrderEvent.class));
        verify(salesOrderRepository).save(order);
    }

    @Test
    void transition_preparingWhenCodUnpaidAndFull_succeeds() {
        SalesOrder order = baseOrder(18L, OrderState.CONFIRMED, PaymentStatus.UNPAID, AllocationStatus.FULL);
        order.setPaymentMethod(PaymentMethod.COD);
        order.setFulfillmentMethod(FulfillmentMethod.SHOP_DELIVERY);
        when(salesOrderRepository.findWithDetailsById(18L)).thenReturn(Optional.of(order));
        when(userRepository.findById(9L)).thenReturn(Optional.of(actor));

        service.transition(18L, OrderState.PREPARING, 9L);

        assertThat(order.getState()).isEqualTo(OrderState.PREPARING);
        verify(salesOrderRepository).save(order);
    }

    @Test
    void transition_preparingWhenCashShopDeliveryUnpaid_rejected() {
        // cash + shop_delivery không còn COD — phải thu đủ trước khi soạn.
        SalesOrder order = baseOrder(19L, OrderState.CONFIRMED, PaymentStatus.UNPAID, AllocationStatus.FULL);
        order.setPaymentMethod(PaymentMethod.CASH);
        order.setFulfillmentMethod(FulfillmentMethod.SHOP_DELIVERY);
        when(salesOrderRepository.findWithDetailsById(19L)).thenReturn(Optional.of(order));
        when(userRepository.findById(9L)).thenReturn(Optional.of(actor));

        assertThatThrownBy(() -> service.transition(19L, OrderState.PREPARING, 9L))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("đã thanh toán đủ");
        assertThat(order.getState()).isEqualTo(OrderState.CONFIRMED);
    }

    @Test
    void create_cashShopDelivery_staysCash_notCod() {
        com.hbsisms.feature.customer.CustomerAddress address = new com.hbsisms.feature.customer.CustomerAddress();
        setId(address, 55L);
        address.setRecipientName("An");
        address.setPhone("0912345678");
        address.setDistanceKm(new BigDecimal("5"));
        when(customerRepository.findById(1L)).thenReturn(Optional.of(retailCustomer));
        when(customerAddressRepository.findByIdAndCustomerId(55L, 1L)).thenReturn(Optional.of(address));
        when(userRepository.findById(9L)).thenReturn(Optional.of(actor));
        when(pricingService.resolve(any(PricingRequest.class))).thenReturn(priced(false));
        when(productVariantRepository.findById(10L)).thenReturn(Optional.of(variant));
        when(salesOrderRepository.save(any(SalesOrder.class))).thenAnswer(inv -> {
            SalesOrder o = inv.getArgument(0);
            if (o.getId() == null) {
                setId(o, ids.incrementAndGet());
            }
            return o;
        });
        when(orderAllocationService.holdForOrder(any(), eq(9L), eq(false))).thenAnswer(inv -> {
            SalesOrder o = inv.getArgument(0);
            o.setAllocationStatus(AllocationStatus.FULL);
            return 1;
        });
        when(salesOrderRepository.findWithDetailsById(anyLong())).thenAnswer(inv -> {
            SalesOrder o = baseOrder(inv.getArgument(0), OrderState.CONFIRMED, PaymentStatus.UNPAID, AllocationStatus.FULL);
            o.setPaymentMethod(PaymentMethod.CASH);
            o.setFulfillmentMethod(FulfillmentMethod.SHOP_DELIVERY);
            return Optional.of(o);
        });

        service.create(
                new OrderInputRequest(
                        1L,
                        null,
                        null,
                        OrderType.RETAIL,
                        SaleChannel.PHONE,
                        PaymentMethod.CASH,
                        FulfillmentMethod.SHOP_DELIVERY,
                        55L,
                        null,
                        BigDecimal.ZERO,
                        null,
                        BigDecimal.ZERO,
                        null,
                        null,
                        List.of(new PricingLineInput(10L, SellUnit.PACK, 1, null))),
                9L);

        verify(salesOrderRepository, org.mockito.Mockito.atLeastOnce()).save(org.mockito.ArgumentMatchers.argThat(
                (SalesOrder o) -> o.getPaymentMethod() == PaymentMethod.CASH
                        && o.getFulfillmentMethod() == FulfillmentMethod.SHOP_DELIVERY));
        verify(pricingService, org.mockito.Mockito.atLeastOnce()).resolve(org.mockito.ArgumentMatchers.argThat(
                (PricingRequest req) -> "cash".equals(req.paymentMethod())));
    }

    @Test
    void create_cod_rejected() {
        assertThatThrownBy(() -> service.create(
                        new OrderInputRequest(
                                1L,
                                null,
                                null,
                                OrderType.RETAIL,
                                SaleChannel.PHONE,
                                PaymentMethod.COD,
                                FulfillmentMethod.SHOP_DELIVERY,
                                55L,
                                null,
                                BigDecimal.ZERO,
                                null,
                                BigDecimal.ZERO,
                                null,
                                null,
                                List.of(new PricingLineInput(10L, SellUnit.PACK, 1, null))),
                        9L))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("Không hỗ trợ COD");
        verify(salesOrderRepository, never()).save(any());
    }

    @Test
    void create_busManualQuote_acceptsFeeWithoutOverrideReason() {
        com.hbsisms.feature.customer.CustomerAddress address = new com.hbsisms.feature.customer.CustomerAddress();
        setId(address, 56L);
        address.setRecipientName("An");
        address.setPhone("0912345678");
        address.setDistanceKm(new BigDecimal("110.00"));
        address.setLatitude(new BigDecimal("20.800000"));
        address.setLongitude(new BigDecimal("106.700000"));

        when(shippingFeeService.quoteForPoint(any(), any(), any(), any()))
                .thenReturn(new com.hbsisms.feature.sales.dto.ShippingQuoteResponse(
                        new BigDecimal("110.00"),
                        false,
                        false,
                        true,
                        null,
                        BigDecimal.ZERO.setScale(2),
                        BigDecimal.ZERO.setScale(2),
                        false,
                        BigDecimal.ZERO.setScale(2),
                        ShippingFeePayer.CUSTOMER,
                        "Đơn giao xa — nhập cước",
                        DeliveryFeeHandler.BUS,
                        true,
                        true));
        when(customerRepository.findById(1L)).thenReturn(Optional.of(retailCustomer));
        when(customerAddressRepository.findByIdAndCustomerId(56L, 1L)).thenReturn(Optional.of(address));
        when(userRepository.findById(9L)).thenReturn(Optional.of(actor));
        when(pricingService.resolve(any(PricingRequest.class))).thenAnswer(inv -> {
            PricingRequest req = inv.getArgument(0);
            BigDecimal ship = req.shippingFee() == null ? BigDecimal.ZERO : req.shippingFee();
            BigDecimal sub = new BigDecimal("100000.00");
            return new PricingResultResponse(
                    List.of(new PricedLineResponse(
                            10L,
                            SellUnit.PACK,
                            1,
                            1,
                            new BigDecimal("100000.00"),
                            PriceBasis.LIST,
                            new BigDecimal("100000.00"),
                            10,
                            0)),
                    sub,
                    sub.add(ship),
                    false,
                    BigDecimal.ZERO.setScale(2));
        });
        when(productVariantRepository.findById(10L)).thenReturn(Optional.of(variant));
        when(salesOrderRepository.save(any(SalesOrder.class))).thenAnswer(inv -> {
            SalesOrder o = inv.getArgument(0);
            if (o.getId() == null) {
                setId(o, ids.incrementAndGet());
            }
            return o;
        });
        when(orderAllocationService.holdForOrder(any(), eq(9L), eq(false))).thenAnswer(inv -> {
            SalesOrder o = inv.getArgument(0);
            o.setAllocationStatus(AllocationStatus.FULL);
            return 1;
        });
        when(salesOrderRepository.findWithDetailsById(anyLong())).thenAnswer(inv -> {
            SalesOrder o = baseOrder(inv.getArgument(0), OrderState.PENDING, PaymentStatus.UNPAID, AllocationStatus.FULL);
            o.setPaymentMethod(PaymentMethod.PAYOS);
            o.setFulfillmentMethod(FulfillmentMethod.SHOP_DELIVERY);
            o.setDeliveryHandler(DeliveryFeeHandler.BUS);
            o.setShippingFee(new BigDecimal("55000.00"));
            o.setTotal(new BigDecimal("155000.00"));
            return Optional.of(o);
        });

        service.create(
                new OrderInputRequest(
                        1L,
                        null,
                        null,
                        OrderType.RETAIL,
                        SaleChannel.PHONE,
                        PaymentMethod.BANK_TRANSFER,
                        FulfillmentMethod.SHOP_DELIVERY,
                        56L,
                        null,
                        new BigDecimal("55000"),
                        null,
                        BigDecimal.ZERO,
                        null,
                        null,
                        List.of(new PricingLineInput(10L, SellUnit.PACK, 1, null))),
                9L);

        verify(salesOrderRepository, org.mockito.Mockito.atLeastOnce()).save(org.mockito.ArgumentMatchers.argThat(
                (SalesOrder o) -> o.getShippingFee() != null
                        && o.getShippingFee().compareTo(new BigDecimal("55000.00")) == 0
                        && o.getDeliveryHandler() == DeliveryFeeHandler.BUS
                        && o.getShippingFeeOverrideReason() == null));
    }

    @Test
    void cancel_releasesHold() {
        SalesOrder order = baseOrder(11L, OrderState.CONFIRMED, PaymentStatus.UNPAID, AllocationStatus.FULL);
        when(salesOrderRepository.findWithDetailsById(11L)).thenReturn(Optional.of(order));
        when(userRepository.findById(9L)).thenReturn(Optional.of(actor));
        when(deliveryRepository.findByOrder_IdOrderByIdAsc(11L)).thenReturn(List.of());
        when(approvalTaskRepository.findByRefTypeAndRefIdAndStatus(any(), eq(11L), any()))
                .thenReturn(Optional.empty());

        service.cancel(11L, "Khách đổi ý", 9L);

        assertThat(order.getState()).isEqualTo(OrderState.CANCELLED);
        assertThat(order.getPaymentStatus()).isEqualTo(PaymentStatus.UNPAID);
        verify(orderAllocationService).releaseForOrder(eq(order), eq(9L), any());
        verify(auditLogService).record(eq(9L), eq("cancel"), eq("sales_order"), eq(11L), any());
        // Khóa QR PayOS còn chờ khi cửa hàng hủy đơn
        verify(payosLinkCanceller).cancelPendingLinks(order, "Cửa hàng hủy đơn");
    }

    @Test
    void cancel_paidOrder_marksRefundPending() {
        SalesOrder order = baseOrder(15L, OrderState.CONFIRMED, PaymentStatus.PAID, AllocationStatus.FULL);
        when(salesOrderRepository.findWithDetailsById(15L)).thenReturn(Optional.of(order));
        when(userRepository.findById(9L)).thenReturn(Optional.of(actor));
        when(deliveryRepository.findByOrder_IdOrderByIdAsc(15L)).thenReturn(List.of());
        when(approvalTaskRepository.findByRefTypeAndRefIdAndStatus(any(), eq(15L), any()))
                .thenReturn(Optional.empty());

        service.cancel(15L, "Khách đổi ý sau khi trả tiền", 9L);

        assertThat(order.getState()).isEqualTo(OrderState.CANCELLED);
        assertThat(order.getPaymentStatus()).isEqualTo(PaymentStatus.REFUND_PENDING);
        verify(orderAllocationService).releaseForOrder(eq(order), eq(9L), any());
        verify(orderEventRepository).save(any(OrderEvent.class));
        verify(auditLogService).record(eq(9L), eq("cancel"), eq("sales_order"), eq(15L), any());
    }

    @Test
    void cancel_depositedOrder_forfeitsDepositKeepsDeposited() {
        SalesOrder order =
                baseOrder(16L, OrderState.AWAITING_SETTLEMENT, PaymentStatus.DEPOSITED, AllocationStatus.FULL);
        when(salesOrderRepository.findWithDetailsById(16L)).thenReturn(Optional.of(order));
        when(userRepository.findById(9L)).thenReturn(Optional.of(actor));
        when(deliveryRepository.findByOrder_IdOrderByIdAsc(16L)).thenReturn(List.of());
        when(approvalTaskRepository.findByRefTypeAndRefIdAndStatus(any(), eq(16L), any()))
                .thenReturn(Optional.empty());

        service.cancel(16L, "Khách bỏ tất toán", 9L);

        assertThat(order.getState()).isEqualTo(OrderState.CANCELLED);
        assertThat(order.getPaymentStatus()).isEqualTo(PaymentStatus.DEPOSITED);
        verify(orderAllocationService)
                .releaseForOrder(eq(order), eq(9L), org.mockito.ArgumentMatchers.contains("mất cọc"));
        verify(payosLinkCanceller).cancelPendingLinks(order, "Cửa hàng hủy đơn");
    }

    @Test
    void cancel_blankReason_returns400() {
        assertThatThrownBy(() -> service.cancel(11L, "   ", 9L))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(api.getMessage()).contains("lý do hủy");
                });
    }

    @Test
    void cancel_nullReason_returns400() {
        assertBadRequest(() -> service.cancel(11L, null, 9L), "Vui lòng nhập lý do hủy");
        verify(salesOrderRepository, never()).findWithDetailsById(any());
        verify(orderAllocationService, never()).releaseForOrder(any(), any(), any());
    }

    @ParameterizedTest
    @EnumSource(
            value = OrderState.class,
            names = {"PENDING", "CONFIRMED"})
    void cancel_pendingOrConfirmedUnpaid_cancelsAndStaysUnpaid(OrderState state) {
        SalesOrder order = baseOrder(21L, state, PaymentStatus.UNPAID, AllocationStatus.FULL);
        when(salesOrderRepository.findWithDetailsById(21L)).thenReturn(Optional.of(order));
        when(userRepository.findById(9L)).thenReturn(Optional.of(actor));
        when(deliveryRepository.findByOrder_IdOrderByIdAsc(21L)).thenReturn(List.of());
        when(approvalTaskRepository.findByRefTypeAndRefIdAndStatus(any(), eq(21L), any()))
                .thenReturn(Optional.empty());

        service.cancel(21L, "Khách đổi ý", 9L);

        assertThat(order.getState()).isEqualTo(OrderState.CANCELLED);
        assertThat(order.getPaymentStatus()).isEqualTo(PaymentStatus.UNPAID);
        verify(orderAllocationService).releaseForOrder(eq(order), eq(9L), any());
    }

    @Test
    void cancel_preparingPartialPaid_returns409UseReturn() {
        SalesOrder order = baseOrder(22L, OrderState.PREPARING, PaymentStatus.PARTIAL, AllocationStatus.FULL);
        when(salesOrderRepository.findWithDetailsById(22L)).thenReturn(Optional.of(order));
        when(userRepository.findById(9L)).thenReturn(Optional.of(actor));

        assertThatThrownBy(() -> service.cancel(22L, "Khách hủy giữa chừng", 9L))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(api.getMessage()).contains("trả hàng");
                });
        assertThat(order.getState()).isEqualTo(OrderState.PREPARING);
        assertThat(order.getPaymentStatus()).isEqualTo(PaymentStatus.PARTIAL);
        verify(orderAllocationService, never()).releaseForOrder(any(), any(), any());
    }

    @Test
    void cancel_preparing_returns409() {
        SalesOrder order = baseOrder(24L, OrderState.PREPARING, PaymentStatus.PAID, AllocationStatus.FULL);
        when(salesOrderRepository.findWithDetailsById(24L)).thenReturn(Optional.of(order));
        when(userRepository.findById(9L)).thenReturn(Optional.of(actor));

        assertThatThrownBy(() -> service.cancel(24L, "Khách đổi ý", 9L))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(api.getMessage()).contains("trả hàng");
                });
        assertThat(order.getState()).isEqualTo(OrderState.PREPARING);
        verify(orderAllocationService, never()).releaseForOrder(any(), any(), any());
    }

    @Test
    void cancel_orderNotFound_returns404() {
        when(salesOrderRepository.findWithDetailsById(999L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.cancel(999L, "Khách đổi ý", 9L))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(api.getMessage()).isEqualTo("Không tìm thấy đơn hàng");
                });
        verify(orderAllocationService, never()).releaseForOrder(any(), any(), any());
    }

    @ParameterizedTest
    @EnumSource(
            value = OrderState.class,
            names = {"DELIVERED", "COMPLETED", "CANCELLED", "PARTIAL", "PREPARING", "TO_SHIP"})
    void cancel_terminalOrDeliveredState_returns409(OrderState state) {
        SalesOrder order = baseOrder(23L, state, PaymentStatus.PAID, AllocationStatus.FULL);
        when(salesOrderRepository.findWithDetailsById(23L)).thenReturn(Optional.of(order));
        when(userRepository.findById(9L)).thenReturn(Optional.of(actor));

        assertThatThrownBy(() -> service.cancel(23L, "Khách đổi ý", 9L))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(api.getMessage()).contains("trả hàng");
                });
        assertThat(order.getState()).isEqualTo(state);
        verify(orderAllocationService, never()).releaseForOrder(any(), any(), any());
        verify(auditLogService, never()).record(any(), eq("cancel"), any(), any(), any());
    }

    @Test
    void receipt_unpaid_returns409() {
        SalesOrder order = baseOrder(16L, OrderState.CONFIRMED, PaymentStatus.UNPAID, AllocationStatus.FULL);
        when(salesOrderRepository.findWithDetailsById(16L)).thenReturn(Optional.of(order));

        assertThatThrownBy(() -> service.receipt(16L, 9L))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(api.getMessage()).contains("thanh toán đủ");
                });
        verify(auditLogService, never()).record(any(), eq("print_receipt"), any(), any(), any());
    }

    @Test
    void receipt_paid_returnsSnapshotAndAuditsReprint() {
        SalesOrder order = baseOrder(17L, OrderState.CONFIRMED, PaymentStatus.PAID, AllocationStatus.FULL);
        order.setCustomerName("Anh Minh");
        order.setPlacedBy(actor);
        when(salesOrderRepository.findWithDetailsById(17L)).thenReturn(Optional.of(order));

        var receipt = service.receipt(17L, 9L);

        assertThat(receipt.code()).isEqualTo("SO-17");
        assertThat(receipt.customerName()).isEqualTo("Anh Minh");
        assertThat(receipt.cashierName()).isEqualTo("NV Ban");
        assertThat(receipt.fulfillmentLabel()).isEqualTo("Nhận tại cửa hàng");
        assertThat(receipt.shipAddressText()).isNull();
        assertThat(receipt.shippingFee()).isEqualByComparingTo("0.00");
        assertThat(receipt.total()).isEqualByComparingTo("100000.00");
        verify(auditLogService).record(eq(9L), eq("print_receipt"), eq("sales_order"), eq(17L), any());
    }

    @Test
    void hasStockShortage_whenAvailableLessThanNeeded_true() {
        PricingResultResponse priced = new PricingResultResponse(
                List.of(new PricedLineResponse(
                        10L,
                        SellUnit.PACK,
                        30,
                        30,
                        new BigDecimal("163000.00"),
                        PriceBasis.QUOTE,
                        new BigDecimal("4890000.00"),
                        2L,
                        28L)),
                new BigDecimal("4890000.00"),
                new BigDecimal("4890000.00"),
                false,
                BigDecimal.ZERO.setScale(2));
        assertThat(SalesOrderService.hasStockShortage(priced)).isTrue();
    }

    @Test
    void hasStockShortage_whenEnoughStock_false() {
        assertThat(SalesOrderService.hasStockShortage(pricedForVariant(10L))).isFalse();
    }

    private SalesOrder baseOrder(long id, OrderState state, PaymentStatus pay, AllocationStatus alloc) {
        SalesOrder order = new SalesOrder();
        setId(order, id);
        order.setCode("SO-" + id);
        order.setCustomer(retailCustomer);
        order.setOrderType(OrderType.RETAIL);
        order.setChannel(SaleChannel.PHONE);
        order.setPaymentMethod(PaymentMethod.CASH);
        order.setPaymentStatus(pay);
        order.setAllocationStatus(alloc);
        order.setFulfillmentMethod(FulfillmentMethod.PICKUP);
        order.setState(state);
        order.setSubtotal(new BigDecimal("100000.00"));
        order.setDiscountTotal(BigDecimal.ZERO.setScale(2));
        order.setShippingFee(BigDecimal.ZERO.setScale(2));
        order.setTotal(new BigDecimal("100000.00"));
        order.setOverLimit(false);
        order.setOverLimitAmount(BigDecimal.ZERO.setScale(2));
        order.setPlacedAt(Instant.now(clock));
        return order;
    }

    private static OrderInputRequest withLines(OrderInputRequest base, List<PricingLineInput> lines) {
        return new OrderInputRequest(
                base.customerId(),
                base.customerName(),
                base.phone(),
                base.orderType(),
                base.channel(),
                base.paymentMethod(),
                base.fulfillmentMethod(),
                base.shipAddressId(),
                base.shipAddress(),
                base.shippingFee(),
                base.shippingFeeOverrideReason(),
                base.discountTotal(),
                base.voucherCode(),
                base.note(),
                lines);
    }

    private static OrderInputRequest withPhone(OrderInputRequest base, String phone) {
        return new OrderInputRequest(
                base.customerId(),
                base.customerName(),
                phone,
                base.orderType(),
                base.channel(),
                base.paymentMethod(),
                base.fulfillmentMethod(),
                base.shipAddressId(),
                base.shipAddress(),
                base.shippingFee(),
                base.shippingFeeOverrideReason(),
                base.discountTotal(),
                base.voucherCode(),
                base.note(),
                base.lines());
    }

    private static void assertBadRequest(Runnable action, String message) {
        assertThatThrownBy(action::run)
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(api.getMessage()).isEqualTo(message);
                });
    }

    private static PricingResultResponse pricedForVariant(long variantId) {
        return new PricingResultResponse(
                List.of(new PricedLineResponse(
                        variantId,
                        SellUnit.PACK,
                        1,
                        1,
                        new BigDecimal("100000.00"),
                        PriceBasis.LIST,
                        new BigDecimal("100000.00"),
                        5,
                        0)),
                new BigDecimal("100000.00"),
                new BigDecimal("100000.00"),
                false,
                BigDecimal.ZERO.setScale(2));
    }

    private PricingResultResponse priced(boolean overLimit) {
        return new PricingResultResponse(
                List.of(new PricedLineResponse(
                        10L,
                        SellUnit.PACK,
                        1,
                        1,
                        new BigDecimal("100000.00"),
                        PriceBasis.LIST,
                        new BigDecimal("100000.00"),
                        5,
                        0)),
                new BigDecimal("100000.00"),
                new BigDecimal("100000.00"),
                overLimit,
                overLimit ? new BigDecimal("50000.00") : BigDecimal.ZERO.setScale(2));
    }

    private OrderInputRequest input(long customerId, PaymentMethod method) {
        return new OrderInputRequest(
                customerId,
                null,
                null,
                OrderType.RETAIL,
                SaleChannel.PHONE,
                method,
                FulfillmentMethod.PICKUP,
                null,
                null,
                BigDecimal.ZERO,
                null,
                BigDecimal.ZERO,
                null,
                null,
                List.of(new PricingLineInput(10L, SellUnit.PACK, 1, null)));
    }

    private OrderInputRequest walkInInput(String customerName) {
        return new OrderInputRequest(
                null,
                customerName,
                "0912345678",
                OrderType.RETAIL,
                SaleChannel.COUNTER,
                PaymentMethod.CASH,
                FulfillmentMethod.PICKUP,
                null,
                null,
                BigDecimal.ZERO,
                null,
                BigDecimal.ZERO,
                null,
                null,
                List.of(new PricingLineInput(10L, SellUnit.PACK, 1, null)));
    }

    /** Stub tối giản — chỉ đủ field assert trong test create. */
    private static OrderDetailResponse stubDetail(SalesOrder order) {
        OrderListItemResponse h = OrderListItemResponse.from(order);
        return new OrderDetailResponse(
                h.id(),
                h.code(),
                h.customerId(),
                h.orderType(),
                h.channel(),
                h.sourceQuoteId(),
                h.paymentMethod(),
                h.paymentTermDays(),
                h.paymentStatus(),
                h.allocationStatus(),
                h.fulfillmentMethod(),
                h.shipAddressId(),
                h.state(),
                h.subtotal(),
                h.discountTotal(),
                h.shippingFee(),
                h.total(),
                h.voucherCode(),
                h.isOverLimit(),
                h.overLimitAmount(),
                h.approvedBy(),
                h.placedBy(),
                h.placedAt(),
                h.holdExpiresAt(),
                h.isPreorder(),
                h.depositAmount(),
                h.depositPercent(),
                h.depositDueAt(),
                h.paidAmount(),
                h.note(),
                h.createdAt(),
                h.updatedAt(),
                h.customerName(),
                h.customerType(),
                null,
                null,
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                BigDecimal.ZERO,
                null,
                null,
                null,
                List.of(),
                true,
                order.getRecipientName(),
                order.getRecipientPhone(),
                order.getShipAddressText(),
                order.getDistanceKm(),
                order.isDistanceEstimated(),
                order.getShippingFeePayer(),
                order.getShippingFeeWaived(),
                order.getShippingFeeOverrideReason(),
                order.getDeliveryHandler(),
                order.getShippingQuoteSentAt(),
                order.getShippingQuoteExpiresAt(),
                order.getShippingQuoteVersion());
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
