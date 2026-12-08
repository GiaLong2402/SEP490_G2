package com.hbsisms.feature.sales;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.hbsisms.feature.payment.PaymentStatus;
import com.hbsisms.feature.system.CustomerOrderNotifier;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class BusShippingQuoteExpireServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-08T10:00:00Z");

    @Mock
    private SalesOrderRepository salesOrderRepository;
    @Mock
    private OrderAllocationService orderAllocationService;
    @Mock
    private OrderEventRepository orderEventRepository;
    @Mock
    private CustomerOrderNotifier customerOrderNotifier;

    private BusShippingQuoteExpireService service;

    @BeforeEach
    void setUp() {
        service = new BusShippingQuoteExpireService(
                salesOrderRepository,
                orderAllocationService,
                orderEventRepository,
                customerOrderNotifier,
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void expireOverdueQuotes_releasesHoldAndMarksExpired() {
        SalesOrder header = quotedOrder(9L);
        SalesOrder detailed = quotedOrder(9L);
        when(salesOrderRepository.findExpiredShippingQuotes(NOW)).thenReturn(List.of(header));
        when(salesOrderRepository.findByIdForUpdate(9L)).thenReturn(Optional.of(header));
        when(salesOrderRepository.findWithDetailsById(9L)).thenReturn(Optional.of(detailed));

        int n = service.expireOverdueQuotes();

        assertThat(n).isEqualTo(1);
        verify(orderAllocationService)
                .releaseForOrder(eq(detailed), isNull(), org.mockito.ArgumentMatchers.contains("Hết hạn"));
        ArgumentCaptor<SalesOrder> saved = ArgumentCaptor.forClass(SalesOrder.class);
        verify(salesOrderRepository).save(saved.capture());
        assertThat(saved.getValue().getState()).isEqualTo(OrderState.EXPIRED);
        assertThat(saved.getValue().getHoldExpiresAt()).isNull();
        assertThat(saved.getValue().getPaymentStatus()).isEqualTo(PaymentStatus.UNPAID);
        verify(orderEventRepository).save(any(OrderEvent.class));
        verify(customerOrderNotifier).notify(eq(detailed), eq("shipping-quote-expired"), any(), any());
    }

    private static SalesOrder quotedOrder(long id) {
        SalesOrder order = new SalesOrder();
        ReflectionTestUtils.setField(order, "id", id);
        order.setCode("SO-BUS-" + id);
        order.setState(OrderState.SHIPPING_QUOTED);
        order.setPaymentStatus(PaymentStatus.UNPAID);
        order.setShippingQuoteExpiresAt(NOW.minusSeconds(60));
        order.setHoldExpiresAt(NOW.minusSeconds(60));
        return order;
    }
}
