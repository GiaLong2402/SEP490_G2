package com.hbsisms.feature.production;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.hbsisms.feature.realtime.RealtimeEventService;
import com.hbsisms.feature.sales.SalesOrder;
import com.hbsisms.feature.system.AuditLogService;
import com.hbsisms.feature.system.OwnerNotifier;
import com.hbsisms.feature.system.StaffNotifier;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.test.util.ReflectionTestUtils;

class LinkedProductionCancellerTest {

    private final ProductionOrderRepository repository = mock(ProductionOrderRepository.class);
    private final MaterialIssueService materialIssueService = mock(MaterialIssueService.class);
    private final StaffNotifier staffNotifier = mock(StaffNotifier.class);
    private final OwnerNotifier ownerNotifier = mock(OwnerNotifier.class);
    private final LinkedProductionCanceller canceller = new LinkedProductionCanceller(
            repository, materialIssueService, mock(AuditLogService.class), staffNotifier, ownerNotifier,
            mock(RealtimeEventService.class), Clock.systemUTC());

    private final SalesOrder salesOrder = new SalesOrder();
    private final ProductionOrder order = new ProductionOrder();

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(salesOrder, "id", 5L);
        salesOrder.setCode("SO-2026-0419");
        ReflectionTestUtils.setField(order, "id", 168L);
        order.setCode("LSX-2026-0168");
        when(repository.findIdsBySalesOrderId(5L)).thenReturn(List.of(168L));
        when(repository.findByIdForUpdate(168L)).thenReturn(Optional.of(order));
    }

    @ParameterizedTest
    @EnumSource(value = ProductionOrderStatus.class, names = {"DRAFT", "APPROVED"})
    void materialsNotIssued_cancelsAndTellsWarehouse(ProductionOrderStatus status) {
        order.setStatus(status);

        canceller.onSalesOrderCancelled(salesOrder, "Khách đổi ý", null);

        assertThat(order.getStatus()).isEqualTo(ProductionOrderStatus.CANCELLED);
        assertThat(order.getCancelReason())
                .isEqualTo("Đơn của khách bị hủy hoặc thay đổi: đơn SO-2026-0419 đã hủy (Khách đổi ý)");
        verify(staffNotifier).notifyRoles(any(), eq("production-cancelled"), any(), contains("LSX-2026-0168"), any());
        verifyNoInteractions(ownerNotifier);
    }

    @ParameterizedTest
    @EnumSource(value = ProductionOrderStatus.class, names = {"IN_PROGRESS", "AWAITING_RECEIPT"})
    void materialsIssued_keepsOrderAndTellsOwner(ProductionOrderStatus status) {
        order.setStatus(status);

        canceller.onSalesOrderCancelled(salesOrder, "Khách đổi ý", null);

        assertThat(order.getStatus()).isEqualTo(status);
        verify(ownerNotifier).notifyOwners(any(), any(), contains("SO-2026-0419"), eq("/production-orders/168"));
        verifyNoInteractions(staffNotifier, materialIssueService);
    }

    @Test
    void finishedOrder_isLeftAlone() {
        order.setStatus(ProductionOrderStatus.COMPLETED);

        canceller.onSalesOrderCancelled(salesOrder, "Khách đổi ý", null);

        assertThat(order.getStatus()).isEqualTo(ProductionOrderStatus.COMPLETED);
        verifyNoInteractions(staffNotifier, ownerNotifier);
    }
}
