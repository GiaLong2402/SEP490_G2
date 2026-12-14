package com.hbsisms.feature.sales;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.hbsisms.feature.catalog.Product;
import com.hbsisms.feature.catalog.ProductVariant;
import com.hbsisms.feature.payment.PaymentStatus;
import com.hbsisms.feature.production.BomExplosionService;
import com.hbsisms.feature.production.ProductionOrder;
import com.hbsisms.feature.production.ProductionOrderRepository;
import com.hbsisms.feature.production.ProductionOrderStatus;
import com.hbsisms.feature.system.BusinessCodeService;
import com.hbsisms.feature.system.NotificationService;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.ArrayList;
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

/** Lệnh SX nháp tự tạo sau cọc đơn đặt trước — đủ SL theo đơn, tách theo loại khay. */
@ExtendWith(MockitoExtension.class)
class PreorderFulfillmentServiceTest {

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

    private PreorderFulfillmentService service;
    private Product product;
    private ProductVariant halfKg;
    private ProductVariant oneKg;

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
                Clock.systemUTC(),
                transactionManager);
        product = new Product();
        ReflectionTestUtils.setField(product, "id", 10L);
        halfKg = variant(21L, 500);
        oneKg = variant(22L, 1000);
    }

    @Test
    void onDepositReceived_twoTraySizes_createsOneDraftPerTrayFullQty() {
        SalesOrder order = preorder(line(halfKg, 3), line(oneKg, 2), line(halfKg, 1));
        stubOrder(order);
        when(productionOrderRepository.findBySalesOrder_Id(1L)).thenReturn(List.of());
        when(businessCodeService.nextProductionOrderCode()).thenReturn("LSX-1", "LSX-2");
        when(bomExplosionService.explode(eq(10L), any())).thenReturn(emptyExplosion());

        service.onDepositReceived(1L, null);

        verify(orderAllocationService, never()).holdForOrder(any(), any(), org.mockito.ArgumentMatchers.anyBoolean());
        ArgumentCaptor<ProductionOrder> saved = ArgumentCaptor.forClass(ProductionOrder.class);
        verify(productionOrderRepository, times(2)).save(saved.capture());
        ProductionOrder first = saved.getAllValues().get(0);
        ProductionOrder second = saved.getAllValues().get(1);
        assertThat(first.getFinishedVariant()).isSameAs(halfKg);
        // 4 khay 0,5 kg → plannedQty quy đổi 1 kg = 2
        assertThat(first.getPlannedQty()).isEqualByComparingTo("2");
        assertThat(second.getFinishedVariant()).isSameAs(oneKg);
        assertThat(second.getPlannedQty()).isEqualByComparingTo("2");
        // 4×0,5 kg → 2; 2×1 kg → 2 — cả hai lệnh explode cùng plannedQty quy đổi 1 kg
        verify(bomExplosionService, times(2)).explode(eq(10L), argEq("2"));
        assertThat(order.getState()).isEqualTo(OrderState.IN_PRODUCTION);
        assertThat(order.getAllocationStatus()).isEqualTo(AllocationStatus.INCOMING);
        assertThat(order.getLines()).allMatch(l -> l.getOutstandingQty() == l.getQtyKhay());
    }

    @Test
    void onDepositReceived_fillsDueDateOneDayBeforePromised() {
        SalesOrder order = preorder(line(oneKg, 2));
        java.time.LocalDate promised =
                java.time.LocalDate.now(java.time.ZoneId.of("Asia/Ho_Chi_Minh")).plusDays(5);
        SalesRequest request = new SalesRequest();
        request.setExpectedDate(promised);
        Quote quote = new Quote();
        quote.setRequest(request);
        order.setSourceQuote(quote);
        stubOrder(order);
        when(productionOrderRepository.findBySalesOrder_Id(1L)).thenReturn(new ArrayList<>());
        when(businessCodeService.nextProductionOrderCode()).thenReturn("LSX-1");
        when(bomExplosionService.explode(eq(10L), any())).thenReturn(emptyExplosion());

        service.onDepositReceived(1L, null);

        ArgumentCaptor<ProductionOrder> saved = ArgumentCaptor.forClass(ProductionOrder.class);
        verify(productionOrderRepository).save(saved.capture());
        assertThat(saved.getValue().getPlannedDueDate()).isEqualTo(promised.minusDays(1));
    }

    @Test
    void onDepositReceived_draftForTrayAlreadyExists_onlyCreatesMissingTray() {
        SalesOrder order = preorder(line(halfKg, 3), line(oneKg, 2));
        stubOrder(order);
        when(productionOrderRepository.findBySalesOrder_Id(1L))
                .thenReturn(List.of(existingDraft(halfKg, ProductionOrderStatus.DRAFT)));
        when(businessCodeService.nextProductionOrderCode()).thenReturn("LSX-2");
        when(bomExplosionService.explode(eq(10L), any())).thenReturn(emptyExplosion());

        service.onDepositReceived(1L, null);

        ArgumentCaptor<ProductionOrder> saved = ArgumentCaptor.forClass(ProductionOrder.class);
        verify(productionOrderRepository).save(saved.capture());
        assertThat(saved.getValue().getFinishedVariant()).isSameAs(oneKg);
        assertThat(saved.getValue().getPlannedQty()).isEqualByComparingTo("2");
    }

    @Test
    void onDepositReceived_cancelledDraftForTray_createsAgain() {
        SalesOrder order = preorder(line(halfKg, 3));
        stubOrder(order);
        when(productionOrderRepository.findBySalesOrder_Id(1L))
                .thenReturn(List.of(existingDraft(halfKg, ProductionOrderStatus.CANCELLED)));
        when(businessCodeService.nextProductionOrderCode()).thenReturn("LSX-2");
        when(bomExplosionService.explode(eq(10L), any())).thenReturn(emptyExplosion());

        service.onDepositReceived(1L, null);

        verify(productionOrderRepository).save(any(ProductionOrder.class));
    }

    @Test
    void onDepositReceived_completedTray_createsDraftForRemainingShortage() {
        SalesOrder order = preorder(line(halfKg, 49));
        stubOrder(order);
        ProductionOrder completed = existingDraft(halfKg, ProductionOrderStatus.COMPLETED);
        completed.setPlannedQty(new BigDecimal("50.0000"));
        when(productionOrderRepository.findBySalesOrder_Id(1L)).thenReturn(new ArrayList<>(List.of(completed)));
        when(businessCodeService.nextProductionOrderCode()).thenReturn("LSX-new");
        // Code hiện tại gọi explode(productId, qty) — bản 3 tham số đã bỏ (20693c7).
        when(bomExplosionService.explode(eq(10L), any())).thenReturn(emptyExplosion());

        service.onDepositReceived(1L, null);

        ArgumentCaptor<ProductionOrder> saved = ArgumentCaptor.forClass(ProductionOrder.class);
        verify(productionOrderRepository).save(saved.capture());
        // Lệnh cũ đã COMPLETED không tính → tạo lệnh mới cho cả 49 khay 0,5 kg;
        // plannedQty của lệnh SX = khay quy đổi 1 kg → 49 × 0,5 = 24,5.
        assertThat(saved.getValue().getPlannedQty()).isEqualByComparingTo("24.5");
        assertThat(saved.getValue().getFinishedVariant()).isSameAs(halfKg);
    }

    @Test
    void onDepositReceived_legacyDraftWithoutTray_doesNotDuplicate() {
        SalesOrder order = preorder(line(halfKg, 3), line(oneKg, 2));
        stubOrder(order);
        when(productionOrderRepository.findBySalesOrder_Id(1L))
                .thenReturn(List.of(existingDraft(null, ProductionOrderStatus.DRAFT)));

        service.onDepositReceived(1L, null);

        verify(productionOrderRepository, never()).save(any(ProductionOrder.class));
        verify(bomExplosionService, never()).explode(any(), any());
    }

    @Test
    void onFullyPaid_retailPendingFull_goesPreparing() {
        SalesOrder order = retailPendingPaid();
        order.setAllocationStatus(AllocationStatus.FULL);
        when(salesOrderRepository.findWithDetailsById(1L)).thenReturn(Optional.of(order));

        service.onFullyPaid(1L, null);

        assertThat(order.getState()).isEqualTo(OrderState.PREPARING);
        assertThat(order.getHoldExpiresAt()).isNull();
        verify(orderEventRepository).save(any(OrderEvent.class));
        verify(salesOrderRepository).save(order);
    }

    @Test
    void onFullyPaid_preorderAwaitingSettlement_goesPreparing() {
        SalesOrder order = preorder(line(halfKg, 0));
        order.setState(OrderState.AWAITING_SETTLEMENT);
        order.setPaymentStatus(PaymentStatus.PAID);
        order.setAllocationStatus(AllocationStatus.FULL);
        when(salesOrderRepository.findWithDetailsById(1L)).thenReturn(Optional.of(order));

        service.onFullyPaid(1L, null);

        assertThat(order.getState()).isEqualTo(OrderState.PREPARING);
        verify(orderEventRepository).save(any(OrderEvent.class));
    }

    @Test
    void advanceToSettlement_notifiesSalesOnlyWhenOrderFullyHeld() {
        com.hbsisms.feature.system.StaffNotifier staff = org.mockito.Mockito.mock(com.hbsisms.feature.system.StaffNotifier.class);
        service.setStaffNotifier(staff);
        SalesOrder order = preorder(line(halfKg, 2));
        order.setState(OrderState.IN_PRODUCTION);
        order.setTotal(new BigDecimal("2000000"));
        order.setPaidAmount(new BigDecimal("500000"));
        order.getLines().get(0).setOutstandingQty(1);
        stubOrder(order);

        ReflectionTestUtils.invokeMethod(service, "advanceToSettlement", 1L, (Object) null);
        org.mockito.Mockito.verifyNoInteractions(staff);

        order.getLines().get(0).setOutstandingQty(0);
        when(productionOrderRepository.findBySalesOrder_Id(1L)).thenReturn(List.of());
        ReflectionTestUtils.invokeMethod(service, "advanceToSettlement", 1L, (Object) null);

        assertThat(order.getState()).isEqualTo(OrderState.AWAITING_SETTLEMENT);
        verify(staff).notifyRoles(eq(List.of("sales")), eq("order-goods-ready"), any(),
                eq("Đơn SO-2026-0001 đã đủ hàng trong kho. Khách cần thanh toán phần còn lại 1.500.000 đồng."),
                eq("/orders/1"));
    }

    private SalesOrder retailPendingPaid() {
        SalesOrder order = new SalesOrder();
        ReflectionTestUtils.setField(order, "id", 1L);
        order.setCode("SO-2026-0099");
        order.setPreorder(false);
        order.setState(OrderState.PENDING);
        order.setPaymentStatus(PaymentStatus.PAID);
        order.setHoldExpiresAt(java.time.Instant.now().plusSeconds(600));
        order.addLine(line(oneKg, 0));
        return order;
    }

    private void stubOrder(SalesOrder order) {
        when(salesOrderRepository.findWithDetailsById(1L)).thenReturn(Optional.of(order));
    }

    private SalesOrder preorder(SalesOrderLine... lines) {
        SalesOrder order = new SalesOrder();
        ReflectionTestUtils.setField(order, "id", 1L);
        order.setCode("SO-2026-0001");
        order.setPreorder(true);
        order.setState(OrderState.AWAITING_DEPOSIT);
        order.setPaymentStatus(PaymentStatus.DEPOSITED);
        order.setAllocationStatus(AllocationStatus.NONE);
        for (SalesOrderLine line : lines) {
            order.addLine(line);
        }
        return order;
    }

    private static SalesOrderLine line(ProductVariant variant, int qtyKhay) {
        SalesOrderLine line = new SalesOrderLine();
        line.setVariant(variant);
        line.setQty(qtyKhay);
        line.setQtyKhay(qtyKhay);
        line.setOutstandingQty(0);
        return line;
    }

    private ProductionOrder existingDraft(ProductVariant variant, ProductionOrderStatus status) {
        ProductionOrder po = new ProductionOrder();
        po.setProduct(product);
        po.setFinishedVariant(variant);
        po.setStatus(status);
        return po;
    }

    private ProductVariant variant(Long id, int grams) {
        ProductVariant v = new ProductVariant();
        ReflectionTestUtils.setField(v, "id", id);
        v.setProduct(product);
        v.setSku("SKU-" + id);
        v.setUnitWeightG(grams);
        return v;
    }

    private static BomExplosionService.ExplosionResult emptyExplosion() {
        return new BomExplosionService.ExplosionResult(List.of(), BigDecimal.ZERO, List.of());
    }

    private static BigDecimal argEq(String value) {
        return org.mockito.ArgumentMatchers.argThat(v -> v != null && v.compareTo(new BigDecimal(value)) == 0);
    }
}
