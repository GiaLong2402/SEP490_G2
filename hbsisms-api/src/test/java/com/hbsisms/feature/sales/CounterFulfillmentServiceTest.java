package com.hbsisms.feature.sales;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.hbsisms.common.exception.ApiException;
import com.hbsisms.feature.payment.PaymentStatus;
import com.hbsisms.feature.sales.dto.OrderDetailResponse;
import com.hbsisms.feature.system.AuditLogService;
import com.hbsisms.feature.user.UserRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

@ExtendWith(MockitoExtension.class)
class CounterFulfillmentServiceTest {

    @Mock
    private SalesOrderRepository salesOrderRepository;
    @Mock
    private DeliveryRepository deliveryRepository;
    @Mock
    private OrderEventRepository orderEventRepository;
    @Mock
    private OrderAllocationService orderAllocationService;
    @Mock
    private SalesOrderService salesOrderService;
    @Mock
    private UserRepository userRepository;
    @Mock
    private AuditLogService auditLogService;

    private CounterFulfillmentService service;

    @BeforeEach
    void setUp() {
        service = new CounterFulfillmentService(
                salesOrderRepository,
                deliveryRepository,
                orderEventRepository,
                orderAllocationService,
                salesOrderService,
                userRepository,
                auditLogService);
    }

    @Test
    void completeAtCounter_issuesOutAndCompletes() {
        SalesOrder order = paidOrder(9L, OrderState.CONFIRMED);
        when(salesOrderRepository.findWithDetailsById(9L)).thenReturn(Optional.of(order));
        when(orderAllocationService.issueOutHeldForOrder(order, 1L)).thenReturn(5);
        OrderDetailResponse detail = org.mockito.Mockito.mock(OrderDetailResponse.class);
        when(salesOrderService.getDetail(9L)).thenReturn(detail);

        OrderDetailResponse result = service.completeAtCounter(9L, 1L);

        assertThat(result).isSameAs(detail);
        assertThat(order.getState()).isEqualTo(OrderState.COMPLETED);
        verify(orderAllocationService).issueOutHeldForOrder(order, 1L);
        verify(salesOrderRepository).save(order);
        verify(orderEventRepository).save(any(OrderEvent.class));
    }

    @Test
    void completeAtCounter_pickup_closesReadyDelivery() {
        SalesOrder order = paidOrder(9L, OrderState.PREPARING);
        order.setFulfillmentMethod(FulfillmentMethod.PICKUP);
        Delivery ready = new Delivery();
        ready.setOrder(order);
        ready.setState(DeliveryState.READY);
        Delivery failed = new Delivery();
        failed.setOrder(order);
        failed.setState(DeliveryState.FAILED);
        when(salesOrderRepository.findWithDetailsById(9L)).thenReturn(Optional.of(order));
        when(orderAllocationService.issueOutHeldForOrder(order, 1L)).thenReturn(1);
        when(deliveryRepository.findByOrder_IdOrderByIdAsc(9L)).thenReturn(List.of(failed, ready));

        service.completeAtCounter(9L, 1L);

        assertThat(order.getState()).isEqualTo(OrderState.COMPLETED);
        assertThat(ready.getState()).isEqualTo(DeliveryState.DELIVERED);
        assertThat(ready.getDeliveredAt()).isNotNull();
        assertThat(failed.getState()).isEqualTo(DeliveryState.FAILED);
        verify(deliveryRepository).save(ready);
        verify(deliveryRepository, never()).save(failed);
    }

    @Test
    void completeAtCounter_toShip_returns409UseReceivedButton() {
        SalesOrder order = paidOrder(9L, OrderState.TO_SHIP);
        when(salesOrderRepository.findWithDetailsById(9L)).thenReturn(Optional.of(order));

        assertThatThrownBy(() -> service.completeAtCounter(9L, 1L))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(api.getMessage()).contains("Đã nhận");
                });
        verify(orderAllocationService, never()).issueOutHeldForOrder(any(), anyLong());
        verify(salesOrderRepository, never()).save(any());
    }

    @Test
    void completeAtCounter_secondCallIsIdempotent() {
        SalesOrder order = paidOrder(9L, OrderState.COMPLETED);
        when(salesOrderRepository.findWithDetailsById(9L)).thenReturn(Optional.of(order));
        OrderDetailResponse detail = org.mockito.Mockito.mock(OrderDetailResponse.class);
        when(salesOrderService.getDetail(9L)).thenReturn(detail);

        service.completeAtCounter(9L, 1L);
        service.completeAtCounter(9L, 1L);

        verify(orderAllocationService, never()).issueOutHeldForOrder(any(), anyLong());
        verify(salesOrderService, times(2)).getDetail(9L);
    }

    @Test
    void completeAtCounter_rejectsUnpaid() {
        SalesOrder order = paidOrder(9L, OrderState.CONFIRMED);
        order.setPaymentStatus(PaymentStatus.UNPAID);
        when(salesOrderRepository.findWithDetailsById(9L)).thenReturn(Optional.of(order));

        assertThatThrownBy(() -> service.completeAtCounter(9L, 1L))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(api.getMessage()).isEqualTo("Đơn chưa thu đủ — không thể hoàn tất tại quầy");
                });
        verify(orderAllocationService, never()).issueOutHeldForOrder(any(), anyLong());
    }

    @Test
    void completeAtCounter_orderNotFound_returns404() {
        when(salesOrderRepository.findWithDetailsById(999L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.completeAtCounter(999L, 1L))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(api.getMessage()).isEqualTo("Không tìm thấy đơn hàng");
                });
        verify(orderAllocationService, never()).issueOutHeldForOrder(any(), anyLong());
    }

    @Test
    void completeAtCounter_cancelledOrder_returns409() {
        SalesOrder order = paidOrder(9L, OrderState.CANCELLED);
        when(salesOrderRepository.findWithDetailsById(9L)).thenReturn(Optional.of(order));

        assertThatThrownBy(() -> service.completeAtCounter(9L, 1L))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(api.getMessage()).isEqualTo("Đơn đã hủy");
                });
        verify(orderAllocationService, never()).issueOutHeldForOrder(any(), anyLong());
        verify(salesOrderRepository, never()).save(any());
    }

    @Test
    void completeAtCounter_pendingButPaid_returns409NotConfirmed() {
        SalesOrder order = paidOrder(9L, OrderState.PENDING);
        when(salesOrderRepository.findWithDetailsById(9L)).thenReturn(Optional.of(order));

        assertThatThrownBy(() -> service.completeAtCounter(9L, 1L))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(api.getMessage()).isEqualTo("Đơn chưa xác nhận");
                });
        assertThat(order.getState()).isEqualTo(OrderState.PENDING);
        verify(orderAllocationService, never()).issueOutHeldForOrder(any(), anyLong());
        verify(salesOrderRepository, never()).save(any());
    }

    private SalesOrder paidOrder(long id, OrderState state) {
        SalesOrder order = new SalesOrder();
        setId(order, id);
        order.setCode("SO-" + id);
        order.setState(state);
        order.setPaymentStatus(PaymentStatus.PAID);
        order.setOrderType(OrderType.RETAIL);
        order.setChannel(SaleChannel.COUNTER);
        order.setAllocationStatus(AllocationStatus.FULL);
        order.setSubtotal(BigDecimal.TEN);
        order.setDiscountTotal(BigDecimal.ZERO);
        order.setShippingFee(BigDecimal.ZERO);
        order.setTotal(BigDecimal.TEN);
        order.setPlacedAt(Instant.parse("2026-11-09T10:00:00Z"));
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
