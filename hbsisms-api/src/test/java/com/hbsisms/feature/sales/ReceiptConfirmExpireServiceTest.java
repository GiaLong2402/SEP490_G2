package com.hbsisms.feature.sales;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class ReceiptConfirmExpireServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-11T10:00:00Z");
    private static final Instant CUTOFF = NOW.minus(ReceiptConfirmExpireService.RECEIPT_CONFIRM_TIMEOUT);

    @Mock
    private SalesOrderRepository salesOrderRepository;
    @Mock
    private OrderEventRepository orderEventRepository;

    private ReceiptConfirmExpireService newService() {
        return new ReceiptConfirmExpireService(
                salesOrderRepository, orderEventRepository, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void run_pastTimeout_completesOrder() {
        SalesOrder order = deliveredOrder(11L);
        when(salesOrderRepository.findDeliveredAwaitingReceiptPast(CUTOFF)).thenReturn(List.of(order));
        when(salesOrderRepository.findByIdForUpdate(11L)).thenReturn(Optional.of(order));
        when(salesOrderRepository.findById(11L)).thenReturn(Optional.of(order));

        assertThat(newService().run()).isEqualTo(1);

        assertThat(order.getState()).isEqualTo(OrderState.COMPLETED);
        verify(salesOrderRepository).save(order);
        ArgumentCaptor<OrderEvent> event = ArgumentCaptor.forClass(OrderEvent.class);
        verify(orderEventRepository).save(event.capture());
        assertThat(event.getValue().getEventType()).isEqualTo("completed");
        assertThat(event.getValue().getDescription())
                .contains("24 giờ")
                .contains("không xác nhận nhận hàng");
    }

    @Test
    void run_noCandidates_doesNothing() {
        when(salesOrderRepository.findDeliveredAwaitingReceiptPast(CUTOFF)).thenReturn(List.of());

        assertThat(newService().run()).isZero();
        verify(salesOrderRepository, never()).findByIdForUpdate(any());
        verify(orderEventRepository, never()).save(any());
    }

    @Test
    void run_stateChangedBeforeLock_skips() {
        SalesOrder header = deliveredOrder(12L);
        SalesOrder alreadyDone = deliveredOrder(12L);
        alreadyDone.setState(OrderState.COMPLETED);
        when(salesOrderRepository.findDeliveredAwaitingReceiptPast(CUTOFF)).thenReturn(List.of(header));
        when(salesOrderRepository.findByIdForUpdate(12L)).thenReturn(Optional.of(alreadyDone));
        when(salesOrderRepository.findById(12L)).thenReturn(Optional.of(alreadyDone));

        assertThat(newService().run()).isZero();
        verify(salesOrderRepository, never()).save(any());
        verify(orderEventRepository, never()).save(any());
    }

    @Test
    void run_usesCutoffNowMinus24Hours() {
        when(salesOrderRepository.findDeliveredAwaitingReceiptPast(any())).thenReturn(List.of());

        assertThat(newService().run()).isZero();

        ArgumentCaptor<Instant> cutoff = ArgumentCaptor.forClass(Instant.class);
        verify(salesOrderRepository).findDeliveredAwaitingReceiptPast(cutoff.capture());
        assertThat(cutoff.getValue()).isEqualTo(CUTOFF);
    }

    private static SalesOrder deliveredOrder(long id) {
        SalesOrder order = new SalesOrder();
        ReflectionTestUtils.setField(order, "id", id);
        order.setState(OrderState.DELIVERED);
        order.setCode("SO-" + id);
        return order;
    }
}
