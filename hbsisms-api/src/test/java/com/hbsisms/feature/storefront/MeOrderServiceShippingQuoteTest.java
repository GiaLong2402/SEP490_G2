package com.hbsisms.feature.storefront;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.hbsisms.feature.customer.Customer;
import com.hbsisms.feature.payment.Payment;
import com.hbsisms.feature.payment.PaymentMethod;
import com.hbsisms.feature.payment.PaymentRepository;
import com.hbsisms.feature.payment.PaymentStatus;
import com.hbsisms.feature.payment.payos.PayosClient;
import com.hbsisms.feature.payment.payos.PayosLinkService;
import com.hbsisms.feature.payment.payos.dto.PayosLinkResponse;
import com.hbsisms.feature.sales.DeliveryRepository;
import com.hbsisms.feature.sales.OrderAllocationService;
import com.hbsisms.feature.sales.OrderEvent;
import com.hbsisms.feature.sales.OrderEventRepository;
import com.hbsisms.feature.sales.OrderState;
import com.hbsisms.feature.sales.SalesOrder;
import com.hbsisms.feature.sales.SalesOrderRepository;
import com.hbsisms.feature.system.AppConfigService;
import com.hbsisms.feature.system.StaffNotifier;
import com.hbsisms.feature.user.AppUser;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class MeOrderServiceShippingQuoteTest {

    private static final Instant NOW = Instant.parse("2026-12-08T10:00:00Z");

    @Mock
    private SalesOrderRepository salesOrderRepository;
    @Mock
    private DeliveryRepository deliveryRepository;
    @Mock
    private PaymentRepository paymentRepository;
    @Mock
    private OrderEventRepository orderEventRepository;
    @Mock
    private OrderAllocationService orderAllocationService;
    @Mock
    private PayosClient payosClient;
    @Mock
    private PayosLinkService payosLinkService;
    @Mock
    private AppConfigService appConfigService;
    @Mock
    private ShippingQuoteAlertService shippingQuoteAlertService;
    @Mock
    private StaffNotifier staffNotifier;

    private MeOrderService service;
    private Customer customer;

    @BeforeEach
    void setUp() {
        service = new MeOrderService(
                salesOrderRepository,
                deliveryRepository,
                paymentRepository,
                orderEventRepository,
                orderAllocationService,
                payosClient,
                payosLinkService);
        service.setShippingQuoteDependencies(
                appConfigService,
                shippingQuoteAlertService,
                staffNotifier,
                Clock.fixed(NOW, ZoneOffset.UTC));

        AppUser account = new AppUser();
        ReflectionTestUtils.setField(account, "id", 5L);
        customer = new Customer();
        ReflectionTestUtils.setField(customer, "id", 3L);
        customer.setName("An");
        customer.setAccountUser(account);
    }

    @Test
    void agreeShippingQuote_shortensHoldAndCreatesPayosCheckout() {
        SalesOrder order = quotedOrder();
        Payment payment = new Payment();
        payment.setMethod(PaymentMethod.PAYOS);
        payment.setPayosOrderCode(123L);
        payment.setAmount(new BigDecimal("345000.00"));
        payment.setCheckoutUrl("https://pay.example/123");

        stubOwnedOrder(order);
        when(orderAllocationService.netHeldByLot(77L)).thenReturn(Map.of());
        when(appConfigService.paymentHoldMinutes()).thenReturn(20);
        when(payosLinkService.createForCheckout(eq(order), eq(customer), any(Instant.class)))
                .thenReturn(payment);

        PayosLinkResponse response = service.agreeShippingQuote(customer, "SO-BUS-77");

        Instant paymentExpiry = NOW.plusSeconds(20 * 60L);
        assertThat(order.getState()).isEqualTo(OrderState.PENDING);
        assertThat(order.getPaymentStatus()).isEqualTo(PaymentStatus.WAITING);
        assertThat(order.getHoldExpiresAt()).isEqualTo(paymentExpiry);
        assertThat(response.payosOrderCode()).isEqualTo(123L);
        assertThat(response.expiresAt()).isEqualTo(paymentExpiry);
        verify(payosLinkService).createForCheckout(order, customer, paymentExpiry);
        verify(salesOrderRepository).save(order);
        verify(orderEventRepository).save(any(OrderEvent.class));
    }

    @Test
    void disagreeShippingQuote_releasesHoldAndCancelsOrder() {
        SalesOrder order = quotedOrder();
        stubOwnedOrder(order);
        when(deliveryRepository.findByOrder_IdOrderByIdAsc(77L)).thenReturn(List.of());
        when(paymentRepository.findByOrder_IdOrderByPaidAtAscIdAsc(77L)).thenReturn(List.of());
        when(orderEventRepository.findTimelineByOrderId(77L)).thenReturn(List.of());

        var response = service.disagreeShippingQuote(customer, "SO-BUS-77");

        assertThat(order.getState()).isEqualTo(OrderState.CANCELLED);
        assertThat(order.getPaymentStatus()).isEqualTo(PaymentStatus.UNPAID);
        assertThat(order.getHoldExpiresAt()).isNull();
        assertThat(response.state()).isEqualTo(OrderState.CANCELLED.name());
        verify(orderAllocationService).releaseForOrder(eq(order), eq(5L), contains("không đồng ý cước"));
        verify(salesOrderRepository).save(order);
    }

    private void stubOwnedOrder(SalesOrder order) {
        when(salesOrderRepository.findByCodeAndCustomer_Id("SO-BUS-77", 3L))
                .thenReturn(Optional.of(order));
        when(salesOrderRepository.findWithDetailsById(77L)).thenReturn(Optional.of(order));
    }

    private SalesOrder quotedOrder() {
        SalesOrder order = new SalesOrder();
        ReflectionTestUtils.setField(order, "id", 77L);
        order.setCode("SO-BUS-77");
        order.setCustomer(customer);
        order.setState(OrderState.SHIPPING_QUOTED);
        order.setPaymentStatus(PaymentStatus.UNPAID);
        order.setSubtotal(new BigDecimal("300000.00"));
        order.setShippingFee(new BigDecimal("45000.00"));
        order.setTotal(new BigDecimal("345000.00"));
        order.setShippingQuoteExpiresAt(NOW.plusSeconds(6 * 3600L));
        order.setHoldExpiresAt(NOW.plusSeconds(6 * 3600L));
        return order;
    }
}
