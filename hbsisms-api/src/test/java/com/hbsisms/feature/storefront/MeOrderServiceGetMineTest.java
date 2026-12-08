package com.hbsisms.feature.storefront;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.hbsisms.common.exception.ApiException;
import com.hbsisms.feature.customer.Customer;
import com.hbsisms.feature.payment.PaymentRepository;
import com.hbsisms.feature.payment.payos.PayosClient;
import com.hbsisms.feature.sales.Delivery;
import com.hbsisms.feature.sales.DeliveryFailureReason;
import com.hbsisms.feature.sales.DeliveryRepository;
import com.hbsisms.feature.sales.DeliveryState;
import com.hbsisms.feature.sales.OrderAllocationService;
import com.hbsisms.feature.sales.OrderEventRepository;
import com.hbsisms.feature.sales.OrderState;
import com.hbsisms.feature.sales.SalesOrder;
import com.hbsisms.feature.sales.SalesOrderRepository;
import com.hbsisms.feature.storefront.dto.MeOrderDetailResponse;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class MeOrderServiceGetMineTest {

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

    private MeOrderService service;

    @BeforeEach
    void setUp() {
        service = new MeOrderService(
                salesOrderRepository,
                deliveryRepository,
                paymentRepository,
                orderEventRepository,
                orderAllocationService,
                payosClient,
                org.mockito.Mockito.mock(com.hbsisms.feature.payment.payos.PayosLinkService.class));
    }

    @Test
    void getMine_foreignOrderCode_returns404() {
        Customer me = customer(3L);
        when(salesOrderRepository.findByCodeAndCustomer_Id("SO-OTHER", 3L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getMine(me, "SO-OTHER"))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(api.getMessage()).isEqualTo("Không tìm thấy đơn hàng");
                });
    }

    @Test
    void getMine_ownedOrder_returnsDetail() {
        Customer me = customer(3L);
        me.setName("Nguyễn Văn An");
        me.setPhone("0912345678");
        SalesOrder order = ownedOrder(9L, "SO-MINE", me);

        when(salesOrderRepository.findByCodeAndCustomer_Id("SO-MINE", 3L)).thenReturn(Optional.of(order));
        when(salesOrderRepository.findWithDetailsById(9L)).thenReturn(Optional.of(order));
        when(deliveryRepository.findByOrder_IdOrderByIdAsc(9L)).thenReturn(List.of());
        when(paymentRepository.findByOrder_IdOrderByPaidAtAscIdAsc(9L)).thenReturn(List.of());
        when(orderEventRepository.findTimelineByOrderId(9L)).thenReturn(List.of());

        MeOrderDetailResponse detail = service.getMine(me, "SO-MINE");

        assertThat(detail.code()).isEqualTo("SO-MINE");
        assertThat(detail.state()).isEqualTo("PENDING");
        assertThat(detail.customerName()).isEqualTo("Nguyễn Văn An");
        verify(salesOrderRepository).findByCodeAndCustomer_Id("SO-MINE", 3L);
    }

    @Test
    void getMine_failedDelivery_exposesStateAndFailureReason() {
        Customer me = customer(3L);
        me.setName("Nguyễn Văn An");
        me.setPhone("0912345678");
        SalesOrder order = ownedOrder(11L, "SO-FAIL", me);
        order.setState(OrderState.TO_SHIP);

        Delivery failed = new Delivery();
        ReflectionTestUtils.setField(failed, "id", 77L);
        failed.setOrder(order);
        failed.setState(DeliveryState.FAILED);
        failed.setFailureReason(DeliveryFailureReason.CUSTOMER_UNAVAILABLE);
        failed.setScheduledDate(LocalDate.of(2026, 12, 7));
        failed.setTimeWindow("14:00-16:00");

        when(salesOrderRepository.findByCodeAndCustomer_Id("SO-FAIL", 3L)).thenReturn(Optional.of(order));
        when(salesOrderRepository.findWithDetailsById(11L)).thenReturn(Optional.of(order));
        when(deliveryRepository.findByOrder_IdOrderByIdAsc(11L)).thenReturn(List.of(failed));
        when(paymentRepository.findByOrder_IdOrderByPaidAtAscIdAsc(11L)).thenReturn(List.of());
        when(orderEventRepository.findTimelineByOrderId(11L)).thenReturn(List.of());

        MeOrderDetailResponse detail = service.getMine(me, "SO-FAIL");

        assertThat(detail.deliveries()).hasSize(1);
        assertThat(detail.deliveries().get(0).state()).isEqualTo("FAILED");
        assertThat(detail.deliveries().get(0).failureReason()).isEqualTo("CUSTOMER_UNAVAILABLE");
        assertThat(detail.deliveries().get(0).timeWindow()).isEqualTo("14:00-16:00");
    }

    private static Customer customer(long id) {
        Customer customer = new Customer();
        ReflectionTestUtils.setField(customer, "id", id);
        return customer;
    }

    private static SalesOrder ownedOrder(long id, String code, Customer customer) {
        SalesOrder order = new SalesOrder();
        ReflectionTestUtils.setField(order, "id", id);
        order.setCode(code);
        order.setCustomer(customer);
        order.setState(OrderState.PENDING);
        order.setSubtotal(new BigDecimal("100000"));
        order.setDiscountTotal(BigDecimal.ZERO);
        order.setShippingFee(BigDecimal.ZERO);
        order.setTotal(new BigDecimal("100000"));
        ReflectionTestUtils.setField(order, "lines", new ArrayList<>());
        return order;
    }
}
