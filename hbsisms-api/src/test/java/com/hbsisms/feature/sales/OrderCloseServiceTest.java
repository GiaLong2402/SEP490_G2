package com.hbsisms.feature.sales;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.hbsisms.feature.payment.PaymentMethod;
import com.hbsisms.feature.payment.PaymentRepository;
import com.hbsisms.feature.payment.PaymentStatus;
import com.hbsisms.feature.payment.payos.PayosLinkCanceller;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class OrderCloseServiceTest {

    @Mock
    private SalesOrderRepository salesOrderRepository;
    @Mock
    private DeliveryRepository deliveryRepository;
    @Mock
    private SalesReturnRepository salesReturnRepository;
    @Mock
    private OrderEventRepository orderEventRepository;
    @Mock
    private PaymentRepository paymentRepository;
    @Mock
    private PayosLinkCanceller payosLinkCanceller;

    private OrderCloseService service;

    @BeforeEach
    void setUp() {
        service = new OrderCloseService(
                salesOrderRepository,
                deliveryRepository,
                salesReturnRepository,
                orderEventRepository,
                paymentRepository,
                payosLinkCanceller);
        when(payosLinkCanceller.cancelPendingLinks(any(), any())).thenReturn(0);
        when(paymentRepository.findByOrder_IdOrderByPaidAtAscIdAsc(any())).thenReturn(List.of());
        when(salesOrderRepository.save(any(SalesOrder.class))).thenAnswer(inv -> inv.getArgument(0));
        when(orderEventRepository.save(any(OrderEvent.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void cancelAfterFailedDelivery_codUnpaid_setsCancelledUnpaid() {
        SalesOrder order = order(1L, PaymentMethod.COD, PaymentStatus.UNPAID, OrderState.TO_SHIP);
        when(salesOrderRepository.findWithDetailsById(1L)).thenReturn(Optional.of(order));

        service.cancelAfterFailedDelivery(order, null, "giao thất bại DL-1");

        assertThat(order.getState()).isEqualTo(OrderState.CANCELLED);
        assertThat(order.getAllocationStatus()).isEqualTo(AllocationStatus.NONE);
        assertThat(order.getPaymentStatus()).isEqualTo(PaymentStatus.UNPAID);
        ArgumentCaptor<OrderEvent> captor = ArgumentCaptor.forClass(OrderEvent.class);
        verify(orderEventRepository).save(captor.capture());
        assertThat(captor.getValue().getEventType()).isEqualTo("cancelled");
    }

    @Test
    void reconcileIfStuck_failedDelivery_cancelsOrder() {
        SalesOrder order = order(2L, PaymentMethod.COD, PaymentStatus.UNPAID, OrderState.TO_SHIP);
        Delivery failed = new Delivery();
        setId(failed, 20L);
        failed.setState(DeliveryState.FAILED);
        when(salesOrderRepository.findWithDetailsById(2L)).thenReturn(Optional.of(order));
        when(deliveryRepository.findByOrder_IdOrderByIdAsc(2L)).thenReturn(List.of(failed));

        service.reconcileIfStuckAfterFailedDelivery(2L);

        assertThat(order.getState()).isEqualTo(OrderState.CANCELLED);
        verify(salesOrderRepository).save(order);
    }

    @Test
    void reconcileIfStuck_alreadyCancelled_noop() {
        SalesOrder order = order(3L, PaymentMethod.COD, PaymentStatus.UNPAID, OrderState.CANCELLED);
        when(salesOrderRepository.findWithDetailsById(3L)).thenReturn(Optional.of(order));

        service.reconcileIfStuckAfterFailedDelivery(3L);

        verify(deliveryRepository, never()).findByOrder_IdOrderByIdAsc(any());
        verify(salesOrderRepository, never()).save(any());
    }

    private static SalesOrder order(long id, PaymentMethod method, PaymentStatus pay, OrderState state) {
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
