package com.hbsisms.feature.sales;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.hbsisms.feature.payment.PaymentStatus;
import com.hbsisms.feature.payment.payos.PayosLinkCanceller;
import com.hbsisms.feature.production.BomExplosionService;
import com.hbsisms.feature.production.LinkedProductionCanceller;
import com.hbsisms.feature.production.ProductionOrderRepository;
import com.hbsisms.feature.system.AppConfigService;
import com.hbsisms.feature.system.BusinessCodeService;
import com.hbsisms.feature.system.CustomerOrderNotifier;
import com.hbsisms.feature.system.NotificationService;
import com.hbsisms.feature.system.StaffNotifier;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;

/** Đơn đặt trước đã cọc, chờ tất toán: nhắc trước 24 giờ, quá hạn thì tự hủy và giữ cọc. */
@ExtendWith(MockitoExtension.class)
class PreorderSettlementExpireTest {

    private static final Instant NOW = Instant.parse("2026-12-19T10:00:00Z");

    @Mock
    private SalesOrderRepository salesOrderRepository;
    @Mock
    private OrderEventRepository orderEventRepository;
    @Mock
    private OrderAllocationService orderAllocationService;
    @Mock
    private ProductionOrderRepository productionOrderRepository;
    @Mock
    private BomExplosionService bomExplosionService;
    @Mock
    private BusinessCodeService businessCodeService;
    @Mock
    private NotificationService notificationService;
    @Mock
    private PlatformTransactionManager transactionManager;
    @Mock
    private AppConfigService appConfigService;
    @Mock
    private PayosLinkCanceller payosLinkCanceller;
    @Mock
    private LinkedProductionCanceller linkedProductionCanceller;
    @Mock
    private CustomerOrderNotifier customerOrderNotifier;
    @Mock
    private StaffNotifier staffNotifier;

    private PreorderFulfillmentService service;

    @BeforeEach
    void setUp() {
        service = new PreorderFulfillmentService(
                salesOrderRepository,
                orderEventRepository,
                orderAllocationService,
                productionOrderRepository,
                bomExplosionService,
                businessCodeService,
                notificationService,
                Clock.fixed(NOW, ZoneOffset.UTC),
                transactionManager);
        service.setAppConfigService(appConfigService);
        service.setPayosLinkCanceller(payosLinkCanceller);
        service.setLinkedProductionCanceller(linkedProductionCanceller);
        service.setCustomerOrderNotifier(customerOrderNotifier);
        service.setStaffNotifier(staffNotifier);
    }

    @Test
    void overdue_cancelsKeepsDepositAndReleasesStock() {
        SalesOrder order = awaitingSettlement();
        stub(order, NOW.minus(4, ChronoUnit.DAYS));
        when(appConfigService.settlementPaymentDays()).thenReturn(3);

        int cancelled = service.expireOverdueSettlements();

        assertThat(cancelled).isEqualTo(1);
        assertThat(order.getState()).isEqualTo(OrderState.CANCELLED);
        assertThat(order.getPaymentStatus()).isEqualTo(PaymentStatus.DEPOSITED);
        verify(orderAllocationService).releaseForOrder(eq(order), eq(null), anyString());
        verify(payosLinkCanceller).cancelPendingLinks(eq(order), anyString());
        verify(linkedProductionCanceller).onSalesOrderCancelled(eq(order), anyString(), eq(null));
        ArgumentCaptor<OrderEvent> event = ArgumentCaptor.forClass(OrderEvent.class);
        verify(orderEventRepository).save(event.capture());
        assertThat(event.getValue().getEventType()).isEqualTo("cancelled");
        verify(staffNotifier).notifyRoles(any(), eq("order-settlement-expired"), anyString(), anyString(), anyString());
    }

    @Test
    void withinLastDay_remindsOnceWithoutCancelling() {
        SalesOrder order = awaitingSettlement();
        stub(order, NOW.minus(2, ChronoUnit.DAYS).minus(1, ChronoUnit.HOURS));
        when(appConfigService.settlementPaymentDays()).thenReturn(3);
        when(orderEventRepository.existsByOrder_IdAndEventType(1L, PreorderFulfillmentService.SETTLEMENT_REMINDED))
                .thenReturn(false);

        int cancelled = service.expireOverdueSettlements();

        assertThat(cancelled).isZero();
        assertThat(order.getState()).isEqualTo(OrderState.AWAITING_SETTLEMENT);
        verify(customerOrderNotifier).notify(eq(order), eq("settlement-reminder"), anyString(), anyString());
        verify(orderAllocationService, never()).releaseForOrder(any(), any(), anyString());
    }

    @Test
    void disabled_doesNothing() {
        when(appConfigService.settlementPaymentDays()).thenReturn(0);

        assertThat(service.expireOverdueSettlements()).isZero();
        verify(salesOrderRepository, never()).findAwaitingSettlementDepositedPreorders();
    }

    private void stub(SalesOrder order, Instant readyAt) {
        when(salesOrderRepository.findAwaitingSettlementDepositedPreorders()).thenReturn(List.of(order));
        when(salesOrderRepository.findWithDetailsById(1L)).thenReturn(Optional.of(order));
        when(orderEventRepository.findLatestCreatedAt(1L, "awaiting_settlement")).thenReturn(readyAt);
    }

    private static SalesOrder awaitingSettlement() {
        SalesOrder order = new SalesOrder();
        ReflectionTestUtils.setField(order, "id", 1L);
        order.setCode("SO-TEST");
        order.setPreorder(true);
        order.setState(OrderState.AWAITING_SETTLEMENT);
        order.setPaymentStatus(PaymentStatus.DEPOSITED);
        return order;
    }
}
