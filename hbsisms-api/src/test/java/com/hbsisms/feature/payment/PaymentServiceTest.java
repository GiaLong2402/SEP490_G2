package com.hbsisms.feature.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.hbsisms.common.exception.ApiException;
import com.hbsisms.feature.customer.Customer;
import com.hbsisms.feature.customer.CustomerRepository;
import com.hbsisms.feature.customer.CustomerType;
import com.hbsisms.feature.payment.dto.PaymentInputRequest;
import com.hbsisms.feature.payment.dto.PaymentListItemResponse;
import com.hbsisms.feature.payment.dto.PaymentRefundRequest;
import com.hbsisms.feature.sales.FulfillmentMethod;
import com.hbsisms.feature.sales.OrderEventRepository;
import com.hbsisms.feature.sales.OrderState;
import com.hbsisms.feature.sales.OrderType;
import com.hbsisms.feature.sales.SaleChannel;
import com.hbsisms.feature.sales.SalesOrder;
import com.hbsisms.feature.sales.SalesOrderRepository;
import com.hbsisms.feature.sales.SalesReturn;
import com.hbsisms.feature.system.AuditLogService;
import com.hbsisms.feature.system.CustomerOrderNotifier;
import com.hbsisms.feature.user.AppUser;
import com.hbsisms.feature.user.UserRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;

@ExtendWith(MockitoExtension.class)
class PaymentServiceTest {

    @Mock
    private PaymentRepository paymentRepository;
    @Mock
    private SalesOrderRepository salesOrderRepository;
    @Mock
    private CustomerRepository customerRepository;
    @Mock
    private OrderEventRepository orderEventRepository;
    @Mock
    private UserRepository userRepository;
    @Mock
    private AuditLogService auditLogService;
    @Mock
    private com.hbsisms.feature.system.BusinessCodeService businessCodeService;

    private PaymentService service;
    private final Clock clock = Clock.fixed(Instant.parse("2026-11-09T10:00:00Z"), ZoneOffset.UTC);
    private final AtomicLong ids = new AtomicLong(1);

    private Customer customer;
    private AppUser actor;

    @BeforeEach
    void setUp() {
        service = new PaymentService(
                paymentRepository,
                salesOrderRepository,
                customerRepository,
                orderEventRepository,
                userRepository,
                auditLogService,
                businessCodeService,
                org.mockito.Mockito.mock(com.hbsisms.feature.sales.PreorderFulfillmentService.class),
                clock);
        org.mockito.Mockito.lenient()
                .when(businessCodeService.nextPaymentCode())
                .thenReturn("TT-0001");

        customer = new Customer();
        setId(customer, 1L);
        customer.setCode("KH-001");
        customer.setName("An");
        customer.setCustomerType(CustomerType.B2C);
        customer.setActive(true);

        actor = new AppUser();
        setId(actor, 9L);
        actor.setFullName("Thu ngân");
    }

    @Test
    void create_rejectsAmountAboveOutstanding() {
        SalesOrder order = order(5L, OrderState.CONFIRMED, PaymentStatus.UNPAID, "150000.00");
        when(salesOrderRepository.findWithDetailsById(5L)).thenReturn(Optional.of(order));
        when(userRepository.findById(9L)).thenReturn(Optional.of(actor));
        when(paymentRepository.findByOrder_IdOrderByPaidAtAscIdAsc(5L)).thenReturn(List.of());
        when(paymentRepository.sumSuccessfulInByOrderId(5L)).thenReturn(new BigDecimal("50000.00"));

        assertThatThrownBy(() -> service.create(
                        new PaymentInputRequest(
                                1L, 5L, PaymentMethod.CASH, new BigDecimal("100001.00"), null, null),
                        9L))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(api.getMessage()).contains("Phải thu đủ phần còn lại");
                });
    }

    @Test
    void create_rejectsWhenPendingPayosLinkExists() {
        SalesOrder order = order(55L, OrderState.CONFIRMED, PaymentStatus.WAITING, "100000.00");
        when(salesOrderRepository.findWithDetailsById(55L)).thenReturn(Optional.of(order));
        when(userRepository.findById(9L)).thenReturn(Optional.of(actor));

        Payment pendingPayos = new Payment();
        setId(pendingPayos, 901L);
        pendingPayos.setOrder(order);
        pendingPayos.setMethod(PaymentMethod.PAYOS);
        pendingPayos.setDirection(PayDirection.IN);
        pendingPayos.setAmount(new BigDecimal("100000.00"));
        pendingPayos.setStatus(PayTxnStatus.PENDING);
        when(paymentRepository.findByOrder_IdOrderByPaidAtAscIdAsc(55L)).thenReturn(List.of(pendingPayos));

        assertThatThrownBy(() -> service.create(
                        new PaymentInputRequest(
                                1L, 55L, PaymentMethod.CASH, new BigDecimal("100000.00"), null, null),
                        9L))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(api.getMessage()).contains("PayOS");
                });
    }

    @Test
    void create_marksOrderPaidWhenFullyCovered() {
        SalesOrder order = order(6L, OrderState.CONFIRMED, PaymentStatus.UNPAID, "100000.00");
        when(salesOrderRepository.findWithDetailsById(6L)).thenReturn(Optional.of(order));
        when(userRepository.findById(9L)).thenReturn(Optional.of(actor));
        when(customerRepository.findById(1L)).thenReturn(Optional.of(customer));
        when(paymentRepository.findByOrder_IdOrderByPaidAtAscIdAsc(6L)).thenReturn(List.of());
        when(paymentRepository.sumSuccessfulInByOrderId(6L))
                .thenReturn(BigDecimal.ZERO.setScale(2))
                .thenReturn(new BigDecimal("100000.00"));
        when(paymentRepository.save(any(Payment.class))).thenAnswer(inv -> {
            Payment p = inv.getArgument(0);
            setId(p, ids.incrementAndGet());
            return p;
        });
        when(paymentRepository.findWithDetailsById(any())).thenAnswer(inv -> {
            Payment p = new Payment();
            setId(p, inv.getArgument(0));
            p.setCode("TT-0001");
            p.setOrder(order);
            p.setCustomer(customer);
            p.setMethod(PaymentMethod.CASH);
            p.setDirection(PayDirection.IN);
            p.setAmount(new BigDecimal("100000.00"));
            p.setStatus(PayTxnStatus.SUCCESS);
            p.setPaidAt(Instant.now(clock));
            p.setReceivedBy(actor);
            return Optional.of(p);
        });

        service.create(
                new PaymentInputRequest(1L, 6L, PaymentMethod.CASH, new BigDecimal("100000.00"), null, null),
                9L);

        assertThat(order.getPaymentStatus()).isEqualTo(PaymentStatus.PAID);
        verify(salesOrderRepository).save(order);
        verify(orderEventRepository).save(any());
        verify(auditLogService).record(eq(9L), eq("create"), eq("payment"), any(), any());
    }

    @Test
    void create_cancelledOrder_returns409() {
        SalesOrder order = order(7L, OrderState.CANCELLED, PaymentStatus.UNPAID, "100000.00");
        when(salesOrderRepository.findWithDetailsById(7L)).thenReturn(Optional.of(order));
        when(userRepository.findById(9L)).thenReturn(Optional.of(actor));

        assertThatThrownBy(() -> service.create(
                        new PaymentInputRequest(
                                1L, 7L, PaymentMethod.CASH, new BigDecimal("10000.00"), null, null),
                        9L))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getStatus())
                .isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    void markReconcile_setsShortFlag_andAudits() {
        SalesOrder order = order(8L, OrderState.CONFIRMED, PaymentStatus.PAID, "100000.00");
        order.setChannel(SaleChannel.WEB);
        Payment payment = paymentRow(21L, order, PaymentReconcileFlag.NONE);
        payment.setRawPayload(Map.of("needsRefund", true));

        when(paymentRepository.findWithDetailsById(21L)).thenReturn(Optional.of(payment));
        when(paymentRepository.save(payment)).thenReturn(payment);

        PaymentListItemResponse response = service.markReconcile(21L, "short", 9L);

        assertThat(payment.getReconcileFlag()).isEqualTo(PaymentReconcileFlag.SHORT);
        assertThat(response.reconcileFlag()).isEqualTo(PaymentReconcileFlag.SHORT);
        assertThat(response.channel()).isEqualTo(SaleChannel.WEB);
        assertThat(response.needsRefund()).isTrue();
        verify(auditLogService)
                .record(eq(9L), eq("reconcile"), eq("payment"), eq(21L), eq(Map.of("reconcileFlag", "short")));
    }

    @Test
    void markReconcile_clearWithNone_isIdempotent() {
        SalesOrder order = order(9L, OrderState.CONFIRMED, PaymentStatus.PAID, "50000.00");
        Payment payment = paymentRow(22L, order, PaymentReconcileFlag.DUPLICATE);

        when(paymentRepository.findWithDetailsById(22L)).thenReturn(Optional.of(payment));
        when(paymentRepository.save(payment)).thenReturn(payment);

        PaymentListItemResponse first = service.markReconcile(22L, "none", 9L);
        PaymentListItemResponse second = service.markReconcile(22L, "none", 9L);

        assertThat(payment.getReconcileFlag()).isEqualTo(PaymentReconcileFlag.NONE);
        assertThat(first.reconcileFlag()).isEqualTo(PaymentReconcileFlag.NONE);
        assertThat(second.reconcileFlag()).isEqualTo(PaymentReconcileFlag.NONE);
    }

    @Test
    void markReconcile_missingPayment_returns404() {
        when(paymentRepository.findWithDetailsById(404L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.markReconcile(404L, "over", 9L))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    @Test
    void markReconcile_rejectsInvalidFlag() {
        SalesOrder order = order(10L, OrderState.CONFIRMED, PaymentStatus.PAID, "10000.00");
        Payment payment = paymentRow(23L, order, PaymentReconcileFlag.NONE);
        when(paymentRepository.findWithDetailsById(23L)).thenReturn(Optional.of(payment));

        assertThatThrownBy(() -> service.markReconcile(23L, "weird", 9L))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(api.getMessage()).contains("Cờ đối soát");
                });
    }

    @Test
    @SuppressWarnings("unchecked")
    void search_passesStatusChannelOrderIdAndReconcileFlagToSpec() {
        SalesOrder order = order(11L, OrderState.CONFIRMED, PaymentStatus.PAID, "200000.00");
        order.setChannel(SaleChannel.WEB);
        Payment payment = paymentRow(24L, order, PaymentReconcileFlag.OVER);
        when(paymentRepository.findAll(any(Specification.class), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(payment)));

        var page = service.search(null, null, null, "success", "web", 11L, "over", 1, 20);

        assertThat(page.items()).hasSize(1);
        PaymentListItemResponse item = page.items().get(0);
        assertThat(item.channel()).isEqualTo(SaleChannel.WEB);
        assertThat(item.status()).isEqualTo(PayTxnStatus.SUCCESS);
        assertThat(item.reconcileFlag()).isEqualTo(PaymentReconcileFlag.OVER);

        ArgumentCaptor<Pageable> pageableCaptor = ArgumentCaptor.forClass(Pageable.class);
        verify(paymentRepository).findAll(any(Specification.class), pageableCaptor.capture());
        assertThat(pageableCaptor.getValue().getPageNumber()).isZero();
        // Mặc định: giao dịch tạo gần nhất lên đầu
        assertThat(pageableCaptor.getValue().getSort().getOrderFor("id").isDescending()).isTrue();
    }

    @Test
    @SuppressWarnings("unchecked")
    void search_sortAsc_oldestFirst() {
        when(paymentRepository.findAll(any(Specification.class), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of()));

        service.search(null, null, null, null, null, null, null, "asc", 1, 20);

        ArgumentCaptor<Pageable> pageableCaptor = ArgumentCaptor.forClass(Pageable.class);
        verify(paymentRepository).findAll(any(Specification.class), pageableCaptor.capture());
        assertThat(pageableCaptor.getValue().getSort().getOrderFor("id").isAscending()).isTrue();
    }

    @Test
    void search_rejectsInvalidStatus() {
        assertThatThrownBy(() -> service.search(null, null, null, "nope", null, null, null, 1, 20))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus()).isEqualTo(HttpStatus.BAD_REQUEST));
    }

    @Test
    void search_rejectsInvalidChannel() {
        assertThatThrownBy(() -> service.search(null, null, null, null, "telegram", null, null, 1, 20))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus()).isEqualTo(HttpStatus.BAD_REQUEST));
    }

    @Test
    void recordRefund_fullAmount_setsRefundedAndClearsNeedsRefund() {
        SalesOrder order = order(30L, OrderState.PENDING, PaymentStatus.PAID, "100000.00");
        order.setChannel(SaleChannel.WEB);
        Payment source = paymentRow(31L, order, PaymentReconcileFlag.NONE);
        source.setRawPayload(Map.of("needsRefund", true));

        when(userRepository.findById(9L)).thenReturn(Optional.of(actor));
        when(salesOrderRepository.findWithDetailsById(30L)).thenReturn(Optional.of(order));
        when(paymentRepository.sumSuccessfulInByOrderId(30L)).thenReturn(new BigDecimal("100000.00"));
        when(paymentRepository.sumSuccessfulRefundByOrderId(30L))
                .thenReturn(ZERO)
                .thenReturn(new BigDecimal("100000.00"));
        when(paymentRepository.save(any(Payment.class))).thenAnswer(inv -> {
            Payment p = inv.getArgument(0);
            if (p.getId() == null) {
                setId(p, ids.incrementAndGet());
            }
            return p;
        });
        when(paymentRepository.findWithDetailsById(any())).thenAnswer(inv -> {
            Long id = inv.getArgument(0);
            if (id.equals(31L)) {
                return Optional.of(source);
            }
            Payment refund = new Payment();
            setId(refund, id);
            refund.setCode("TT-" + id);
            refund.setOrder(order);
            refund.setCustomer(customer);
            refund.setMethod(PaymentMethod.BANK_TRANSFER);
            refund.setDirection(PayDirection.REFUND);
            refund.setAmount(new BigDecimal("100000.00"));
            refund.setStatus(PayTxnStatus.SUCCESS);
            refund.setReconcileFlag(PaymentReconcileFlag.NONE);
            refund.setPaidAt(Instant.now(clock));
            refund.setReceivedBy(actor);
            return Optional.of(refund);
        });
        CustomerOrderNotifier notifier = org.mockito.Mockito.mock(CustomerOrderNotifier.class);
        service.setCustomerOrderNotifier(notifier);

        PaymentListItemResponse response = service.recordRefund(
                new PaymentRefundRequest(
                        30L, 31L, PaymentMethod.BANK_TRANSFER, new BigDecimal("100000.00"), null, null,
                        null, "https://cdn.example/bill.jpg"),
                9L);

        assertThat(response.direction()).isEqualTo(PayDirection.REFUND);
        assertThat(order.getPaymentStatus()).isEqualTo(PaymentStatus.REFUNDED);
        assertThat(source.getRawPayload()).containsEntry("needsRefund", false);
        verify(orderEventRepository).save(any());
        verify(auditLogService).record(eq(9L), eq("refund"), eq("payment"), any(), any());
        verify(notifier).notify(
                eq(order),
                eq("order-refunded"),
                eq("Đã hoàn tiền đơn hàng"),
                contains("đã được hoàn 100.000đ."));
    }

    @Test
    void recordRefund_partialOverpaid_keepsPaidStatus() {
        // Đơn 2.000đ, khách chuyển 10.000đ (giao dịch đã ghi đúng 10.000đ) → hoàn 8.000đ phần thừa → đơn vẫn PAID
        SalesOrder order = order(40L, OrderState.PREPARING, PaymentStatus.PAID, "2000.00");
        order.setChannel(SaleChannel.WEB);
        Payment source = paymentRow(41L, order, PaymentReconcileFlag.OVER);

        when(userRepository.findById(9L)).thenReturn(Optional.of(actor));
        when(salesOrderRepository.findWithDetailsById(40L)).thenReturn(Optional.of(order));
        when(paymentRepository.sumSuccessfulInByOrderId(40L)).thenReturn(new BigDecimal("10000.00"));
        when(paymentRepository.sumSuccessfulRefundByOrderId(40L))
                .thenReturn(ZERO)
                .thenReturn(new BigDecimal("8000.00"));
        when(paymentRepository.save(any(Payment.class))).thenAnswer(inv -> {
            Payment p = inv.getArgument(0);
            if (p.getId() == null) {
                setId(p, ids.incrementAndGet());
            }
            return p;
        });
        when(paymentRepository.findWithDetailsById(any())).thenAnswer(inv -> {
            Long id = inv.getArgument(0);
            if (id.equals(41L)) {
                return Optional.of(source);
            }
            Payment refund = new Payment();
            setId(refund, id);
            refund.setCode("TT-" + id);
            refund.setOrder(order);
            refund.setCustomer(customer);
            refund.setMethod(PaymentMethod.BANK_TRANSFER);
            refund.setDirection(PayDirection.REFUND);
            refund.setAmount(new BigDecimal("8000.00"));
            refund.setStatus(PayTxnStatus.SUCCESS);
            refund.setReconcileFlag(PaymentReconcileFlag.NONE);
            refund.setPaidAt(Instant.now(clock));
            refund.setReceivedBy(actor);
            return Optional.of(refund);
        });

        PaymentListItemResponse response = service.recordRefund(
                new PaymentRefundRequest(
                        40L, 41L, PaymentMethod.BANK_TRANSFER, new BigDecimal("8000.00"), null, null,
                        null, "https://cdn.example/bill-thua.jpg"),
                9L);

        assertThat(response.direction()).isEqualTo(PayDirection.REFUND);
        assertThat(response.amount()).isEqualByComparingTo("8000");
        assertThat(order.getPaymentStatus()).isEqualTo(PaymentStatus.PAID);
        assertThat(order.getState()).isEqualTo(OrderState.PREPARING); // hoàn tiền không đổi trạng thái đơn
    }

    @Test
    void recordRefund_amountAboveNet_returns409() {
        SalesOrder order = order(32L, OrderState.CONFIRMED, PaymentStatus.PAID, "100000.00");
        when(userRepository.findById(9L)).thenReturn(Optional.of(actor));
        when(salesOrderRepository.findWithDetailsById(32L)).thenReturn(Optional.of(order));
        when(paymentRepository.sumSuccessfulInByOrderId(32L)).thenReturn(new BigDecimal("100000.00"));
        when(paymentRepository.sumSuccessfulRefundByOrderId(32L)).thenReturn(new BigDecimal("40000.00"));

        assertThatThrownBy(() -> service.recordRefund(
                        new PaymentRefundRequest(
                                32L, null, PaymentMethod.CASH, new BigDecimal("70000.00"), null, "Trả tại quầy"),
                        9L))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(api.getMessage()).contains("vượt quá");
                });
    }

    @Test
    void recordRefund_cancelledOrder_stillAllowed() {
        SalesOrder order = order(33L, OrderState.CANCELLED, PaymentStatus.PAID, "50000.00");
        when(userRepository.findById(9L)).thenReturn(Optional.of(actor));
        when(salesOrderRepository.findWithDetailsById(33L)).thenReturn(Optional.of(order));
        when(paymentRepository.sumSuccessfulInByOrderId(33L)).thenReturn(new BigDecimal("50000.00"));
        when(paymentRepository.sumSuccessfulRefundByOrderId(33L))
                .thenReturn(ZERO)
                .thenReturn(new BigDecimal("50000.00"));
        when(paymentRepository.findByOrder_IdOrderByPaidAtAscIdAsc(33L)).thenReturn(List.of());
        when(paymentRepository.save(any(Payment.class))).thenAnswer(inv -> {
            Payment p = inv.getArgument(0);
            setId(p, ids.incrementAndGet());
            return p;
        });
        when(paymentRepository.findWithDetailsById(any())).thenAnswer(inv -> {
            Payment refund = new Payment();
            setId(refund, inv.getArgument(0));
            refund.setCode("TT-R");
            refund.setOrder(order);
            refund.setCustomer(customer);
            refund.setMethod(PaymentMethod.CASH);
            refund.setDirection(PayDirection.REFUND);
            refund.setAmount(new BigDecimal("50000.00"));
            refund.setStatus(PayTxnStatus.SUCCESS);
            refund.setPaidAt(Instant.now(clock));
            return Optional.of(refund);
        });

        PaymentListItemResponse response = service.recordRefund(
                new PaymentRefundRequest(33L, null, PaymentMethod.CASH, new BigDecimal("50000.00"), null, "hoàn sau hủy"),
                9L);

        assertThat(response.direction()).isEqualTo(PayDirection.REFUND);
        assertThat(order.getPaymentStatus()).isEqualTo(PaymentStatus.REFUNDED);
        assertThat(order.getState()).isEqualTo(OrderState.CANCELLED);
    }

    @Test
    void recordRefund_rejectsPayosMethod() {
        assertThatThrownBy(() -> service.recordRefund(
                        new PaymentRefundRequest(
                                34L, null, PaymentMethod.PAYOS, new BigDecimal("10000.00"), null, null),
                        9L))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus()).isEqualTo(HttpStatus.BAD_REQUEST));
    }

    @Test
    void recordRefund_bankTransferWithoutProof_returns400() {
        // Bằng chứng: hoàn chuyển khoản phải có ảnh bill (mã giao dịch không còn thay thế được)
        assertThatThrownBy(() -> service.recordRefund(
                        new PaymentRefundRequest(
                                35L, null, PaymentMethod.BANK_TRANSFER, new BigDecimal("10000.00"), "FT123", "ghi chú",
                                null, "  "),
                        9L))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("ảnh bill");
    }

    @Test
    void recordRefund_cashWithoutNote_returns400() {
        // Bằng chứng: hoàn tiền mặt phải ghi rõ đã trả cho ai, ở đâu
        assertThatThrownBy(() -> service.recordRefund(
                        new PaymentRefundRequest(35L, null, PaymentMethod.CASH, new BigDecimal("10000.00"), null, null),
                        9L))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("tiền mặt");
    }

    @Test
    void recordRefundForSalesReturn_linksReturnAndProof() {
        SalesOrder order = order(60L, OrderState.CANCELLED, PaymentStatus.REFUND_PENDING, "200000.00");
        SalesReturn slip = new SalesReturn();
        setId(slip, 70L);
        slip.setCode("TH-2026-0009");
        slip.setOrder(order);
        when(userRepository.findById(9L)).thenReturn(Optional.of(actor));
        when(salesOrderRepository.findWithDetailsById(60L)).thenReturn(Optional.of(order));
        when(paymentRepository.sumSuccessfulInByOrderId(60L)).thenReturn(new BigDecimal("200000.00"));
        when(paymentRepository.sumSuccessfulRefundByOrderId(60L))
                .thenReturn(ZERO)
                .thenReturn(new BigDecimal("140000.00"));
        when(paymentRepository.findByOrder_IdOrderByPaidAtAscIdAsc(60L)).thenReturn(List.of());
        ArgumentCaptor<Payment> saved = ArgumentCaptor.forClass(Payment.class);
        when(paymentRepository.save(saved.capture())).thenAnswer(inv -> {
            Payment p = inv.getArgument(0);
            if (p.getId() == null) {
                setId(p, ids.incrementAndGet());
            }
            return p;
        });
        when(paymentRepository.findWithDetailsById(any())).thenAnswer(inv -> Optional.of(saved.getValue()));

        PaymentListItemResponse response = service.recordRefundForSalesReturn(
                slip, PaymentMethod.BANK_TRANSFER, new BigDecimal("140000.00"), "https://cdn.example/bill.jpg", null, 9L);

        Payment refund = saved.getValue();
        assertThat(refund.getSalesReturn()).isSameAs(slip);
        assertThat(refund.getProofUrl()).isEqualTo("https://cdn.example/bill.jpg");
        assertThat(refund.getReference()).isEqualTo("TH-2026-0009");
        assertThat(response.salesReturnCode()).isEqualTo("TH-2026-0009");
        assertThat(response.proofUrl()).isEqualTo("https://cdn.example/bill.jpg");
        assertThat(order.getPaymentStatus()).isEqualTo(PaymentStatus.PARTIAL);
    }

    @Test
    void attachRefundProof_syncsSalesReturn() {
        SalesOrder order = order(61L, OrderState.CANCELLED, PaymentStatus.REFUNDED, "100000.00");
        SalesReturn slip = new SalesReturn();
        setId(slip, 71L);
        slip.setCode("TH-2026-0010");
        Payment refund = paymentRow(62L, order, PaymentReconcileFlag.NONE);
        refund.setDirection(PayDirection.REFUND);
        refund.setSalesReturn(slip);
        when(paymentRepository.findWithDetailsById(62L)).thenReturn(Optional.of(refund));

        service.attachRefundProof(62L, "https://cdn.example/new.jpg", 9L);

        assertThat(refund.getProofUrl()).isEqualTo("https://cdn.example/new.jpg");
        assertThat(slip.getRefundProofUrl()).isEqualTo("https://cdn.example/new.jpg");
    }

    @Test
    void attachRefundProof_onIncomingPayment_returns409() {
        SalesOrder order = order(63L, OrderState.CONFIRMED, PaymentStatus.PAID, "100000.00");
        Payment in = paymentRow(64L, order, PaymentReconcileFlag.NONE);
        when(paymentRepository.findWithDetailsById(64L)).thenReturn(Optional.of(in));

        assertThatThrownBy(() -> service.attachRefundProof(64L, "https://cdn.example/x.jpg", 9L))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus()).isEqualTo(HttpStatus.CONFLICT));
    }

    @Test
    void create_withoutOrder_returns400() {
        assertThatThrownBy(() -> service.create(
                        new PaymentInputRequest(1L, null, PaymentMethod.CASH, new BigDecimal("100000.00"), null, null),
                        9L))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("đơn hàng");
    }

    @Test
    void recordRefundForSalesReturn_cash_createsRefundPayment() {
        SalesOrder order = order(61L, OrderState.DELIVERED, PaymentStatus.PAID, "150000.00");
        order.setPaymentMethod(PaymentMethod.CASH);
        when(salesOrderRepository.findWithDetailsById(61L)).thenReturn(Optional.of(order));
        when(userRepository.findById(9L)).thenReturn(Optional.of(actor));
        when(paymentRepository.sumSuccessfulInByOrderId(61L)).thenReturn(new BigDecimal("150000.00"));
        // netPaid ×2: validate refund → applyOrderPaymentStatus
        when(paymentRepository.sumSuccessfulRefundByOrderId(61L))
                .thenReturn(ZERO)
                .thenReturn(new BigDecimal("150000.00"));
        SalesReturn slip = new SalesReturn();
        setId(slip, 72L);
        slip.setCode("TH-2026-0010");
        slip.setOrder(order);
        org.mockito.Mockito.lenient().when(paymentRepository.findCodesByPrefix("TT-")).thenReturn(List.of());
        when(paymentRepository.save(any(Payment.class))).thenAnswer(inv -> {
            Payment p = inv.getArgument(0);
            if (p.getId() == null) {
                setId(p, ids.incrementAndGet());
            }
            return p;
        });
        when(paymentRepository.findWithDetailsById(any())).thenAnswer(inv -> {
            Payment refund = new Payment();
            setId(refund, inv.getArgument(0));
            refund.setCode("TT-99");
            refund.setOrder(order);
            refund.setCustomer(customer);
            refund.setMethod(PaymentMethod.CASH);
            refund.setDirection(PayDirection.REFUND);
            refund.setAmount(new BigDecimal("150000.00"));
            refund.setStatus(PayTxnStatus.SUCCESS);
            refund.setReconcileFlag(PaymentReconcileFlag.NONE);
            refund.setPaidAt(Instant.now(clock));
            refund.setReceivedBy(actor);
            return Optional.of(refund);
        });
        when(paymentRepository.findByOrder_IdOrderByPaidAtAscIdAsc(61L)).thenReturn(List.of());

        service.recordRefundForSalesReturn(
                slip, PaymentMethod.CASH, new BigDecimal("150000.00"), null, "Trả tại quầy", 9L);

        ArgumentCaptor<Payment> saved = ArgumentCaptor.forClass(Payment.class);
        verify(paymentRepository).save(saved.capture());
        assertThat(saved.getValue().getDirection()).isEqualTo(PayDirection.REFUND);
        assertThat(saved.getValue().getAmount()).isEqualByComparingTo("150000.00");
        assertThat(saved.getValue().getMethod()).isEqualTo(PaymentMethod.CASH);
        assertThat(saved.getValue().getNote()).isEqualTo("Hoàn phiếu trả TH-2026-0010: Trả tại quầy");
        assertThat(order.getPaymentStatus()).isEqualTo(PaymentStatus.REFUNDED);
    }

    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(2);

    private Payment paymentRow(long id, SalesOrder order, PaymentReconcileFlag flag) {
        Payment payment = new Payment();
        setId(payment, id);
        payment.setCode("TT-" + id);
        payment.setOrder(order);
        payment.setCustomer(customer);
        payment.setMethod(PaymentMethod.PAYOS);
        payment.setDirection(PayDirection.IN);
        payment.setAmount(order.getTotal());
        payment.setStatus(PayTxnStatus.SUCCESS);
        payment.setReconcileFlag(flag);
        payment.setGateway("payos");
        payment.setPaidAt(Instant.now(clock));
        payment.setReceivedBy(actor);
        return payment;
    }

    private SalesOrder order(long id, OrderState state, PaymentStatus pay, String total) {
        SalesOrder order = new SalesOrder();
        setId(order, id);
        order.setCode("SO-" + id);
        order.setCustomer(customer);
        order.setOrderType(OrderType.RETAIL);
        order.setChannel(SaleChannel.COUNTER);
        order.setPaymentMethod(PaymentMethod.CASH);
        order.setPaymentStatus(pay);
        order.setFulfillmentMethod(FulfillmentMethod.PICKUP);
        order.setState(state);
        order.setSubtotal(new BigDecimal(total));
        order.setDiscountTotal(BigDecimal.ZERO.setScale(2));
        order.setShippingFee(BigDecimal.ZERO.setScale(2));
        order.setTotal(new BigDecimal(total));
        order.setPlacedAt(Instant.now(clock));
        return order;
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
