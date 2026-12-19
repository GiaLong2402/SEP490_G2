package com.hbsisms.feature.sales;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.hbsisms.common.exception.ApiException;
import com.hbsisms.feature.catalog.Product;
import com.hbsisms.feature.catalog.ProductVariant;
import com.hbsisms.feature.costing.CostingService;
import com.hbsisms.feature.inventory.LedgerEntryType;
import com.hbsisms.feature.inventory.Location;
import com.hbsisms.feature.inventory.Lot;
import com.hbsisms.feature.inventory.LotRepository;
import com.hbsisms.feature.inventory.Stock;
import com.hbsisms.feature.inventory.StockLedger;
import com.hbsisms.feature.inventory.StockLedgerRepository;
import com.hbsisms.feature.inventory.StockMutation;
import com.hbsisms.feature.inventory.StockRepository;
import com.hbsisms.feature.inventory.StockService;
import com.hbsisms.feature.payment.PaymentStatus;
import com.hbsisms.feature.system.AppConfigService;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class OrderAllocationServiceTest {

    @Mock
    private StockRepository stockRepository;
    @Mock
    private StockLedgerRepository stockLedgerRepository;
    @Mock
    private StockService stockService;
    @Mock
    private LotRepository lotRepository;
    @Mock
    private SalesOrderRepository salesOrderRepository;
    @Mock
    private SalesOrderLineRepository salesOrderLineRepository;
    @Mock
    private AppConfigService appConfigService;
    @Mock
    private CostingService costingService;

    private OrderAllocationService service;
    private final Clock clock = Clock.fixed(Instant.parse("2026-11-09T10:00:00Z"), ZoneOffset.UTC);

    private ProductVariant variant;
    private Lot lot;
    private Location location;
    private Stock stockRow;

    @BeforeEach
    void setUp() {
        service = new OrderAllocationService(
                stockRepository,
                stockLedgerRepository,
                stockService,
                lotRepository,
                salesOrderRepository,
                salesOrderLineRepository,
                appConfigService,
                costingService,
                clock);
        // Mặc định chưa có WAC TP → fallback giá lô (giữ assert cũ).
        lenient().when(costingService.currentFinishedAvgUnitCost(anyLong())).thenReturn(Optional.empty());
        Product product = new Product();
        product.setName("Tôm");
        variant = new ProductVariant();
        setId(variant, 1L);
        variant.setSku("TOM-1");
        variant.setProduct(product);
        lot = new Lot();
        setId(lot, 10L);
        lot.setLotCode("LOT-A");
        lot.setVariant(variant);
        lot.setExpDate(LocalDate.of(2026, 12, 1));
        location = new Location();
        setId(location, 100L);
        location.setCode("A1");
        location.setZone("cold");
        stockRow = new Stock();
        setId(stockRow, 50L);
        stockRow.setVariant(variant);
        stockRow.setLot(lot);
        stockRow.setLocation(location);
        stockRow.setQtyAvailable(5);
        stockRow.setQtyHeld(0);
    }

    @Test
    void holdForOrder_fefoHoldsAvailableQtyAndSetsOutstanding() {
        when(stockLedgerRepository.findByRefTypeAndRefIdForAllocation("sales_order", 7L))
                .thenReturn(List.of());
        when(stockRepository.findFefoCandidates(eq(1L), any(LocalDate.class)))
                .thenReturn(List.of(stockRow));
        when(stockRepository.findById(50L)).thenReturn(Optional.of(stockRow));
        when(appConfigService.paymentHoldMinutes()).thenReturn(15);

        SalesOrder order = order(7L, SaleChannel.WEB, PaymentStatus.UNPAID, 8);
        int held = service.holdForOrder(order, 1L, true);

        assertThat(held).isEqualTo(5);
        assertThat(order.getLines().get(0).getOutstandingQty()).isEqualTo(3);
        assertThat(order.getAllocationStatus()).isEqualTo(AllocationStatus.HELD);
        assertThat(order.getHoldExpiresAt()).isEqualTo(Instant.parse("2026-11-09T10:15:00Z"));

        ArgumentCaptor<StockMutation> captor = ArgumentCaptor.forClass(StockMutation.class);
        verify(stockService).hold(captor.capture());
        assertThat(captor.getValue().qty()).isEqualTo(5);
        assertThat(captor.getValue().lotId()).isEqualTo(10L);
    }

    @Test
    void holdForOrder_salesPayos_usesPaymentHoldMinutes() {
        when(stockLedgerRepository.findByRefTypeAndRefIdForAllocation("sales_order", 7L))
                .thenReturn(List.of());
        when(stockRepository.findFefoCandidates(eq(1L), any(LocalDate.class)))
                .thenReturn(List.of(stockRow));
        when(stockRepository.findById(50L)).thenReturn(Optional.of(stockRow));
        when(appConfigService.paymentHoldMinutes()).thenReturn(15);

        SalesOrder order = order(7L, SaleChannel.PHONE, PaymentStatus.WAITING, 3);
        order.setPaymentMethod(com.hbsisms.feature.payment.PaymentMethod.PAYOS);
        int held = service.holdForOrder(order, 1L, true);

        assertThat(held).isEqualTo(3);
        assertThat(order.getHoldExpiresAt()).isEqualTo(Instant.parse("2026-11-09T10:15:00Z"));
    }

    @Test
    void holdForOrder_disallowOutstanding_whenShort_throws409() {
        when(stockLedgerRepository.findByRefTypeAndRefIdForAllocation("sales_order", 7L))
                .thenReturn(List.of())
                .thenReturn(List.of(ledger(LedgerEntryType.HOLD, -5)));
        when(stockRepository.findFefoCandidates(eq(1L), any(LocalDate.class)))
                .thenReturn(List.of(stockRow));
        when(stockRepository.findById(50L)).thenReturn(Optional.of(stockRow));

        SalesOrder order = order(7L, SaleChannel.COUNTER, PaymentStatus.UNPAID, 8);

        assertThatThrownBy(() -> service.holdForOrder(order, 1L, false))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.getStatus().value()).isEqualTo(409);
                    assertThat(api.getMessage()).contains("Không đủ hàng");
                });
        verify(stockService).release(any());
        assertThat(order.getLines().get(0).getOutstandingQty()).isZero();
    }

    @Test
    void holdForOrder_contentionSkipsConflictedLot() {
        when(stockLedgerRepository.findByRefTypeAndRefIdForAllocation("sales_order", 7L))
                .thenReturn(List.of());
        when(stockRepository.findFefoCandidates(eq(1L), any(LocalDate.class)))
                .thenReturn(List.of(stockRow));
        when(stockRepository.findById(50L)).thenReturn(Optional.of(stockRow));
        when(stockService.hold(any())).thenThrow(ApiException.conflict("Không đủ tồn kho"));
        when(appConfigService.salesUnpaidHoldHours()).thenReturn(24);

        SalesOrder order = order(7L, SaleChannel.COUNTER, PaymentStatus.UNPAID, 3);
        int held = service.holdForOrder(order, 1L, true);

        assertThat(held).isZero();
        assertThat(order.getLines().get(0).getOutstandingQty()).isEqualTo(3);
        assertThat(order.getAllocationStatus()).isEqualTo(AllocationStatus.INCOMING);
    }

    @Test
    void twoOrders_onlyOneWinsLastTray() {
        AtomicInteger available = new AtomicInteger(1);
        when(stockLedgerRepository.findByRefTypeAndRefIdForAllocation(eq("sales_order"), any()))
                .thenReturn(List.of());
        when(stockRepository.findFefoCandidates(eq(1L), any(LocalDate.class)))
                .thenReturn(List.of(stockRow));
        when(stockRepository.findById(50L)).thenAnswer(inv -> {
            stockRow.setQtyAvailable(available.get());
            return Optional.of(stockRow);
        });
        when(stockService.hold(any())).thenAnswer(inv -> {
            StockMutation m = inv.getArgument(0);
            if (available.get() < m.qty()) {
                throw ApiException.conflict("Không đủ tồn kho");
            }
            available.addAndGet(-m.qty());
            stockRow.setQtyAvailable(available.get());
            stockRow.setQtyHeld(stockRow.getQtyHeld() + m.qty());
            return stockRow;
        });

        SalesOrder first = order(1L, SaleChannel.COUNTER, PaymentStatus.PAID, 1);
        SalesOrder second = order(2L, SaleChannel.COUNTER, PaymentStatus.PAID, 1);

        assertThat(service.holdForOrder(first, 1L, true)).isEqualTo(1);
        assertThat(service.holdForOrder(second, 1L, true)).isZero();
        assertThat(first.getAllocationStatus()).isEqualTo(AllocationStatus.FULL);
        assertThat(second.getAllocationStatus()).isEqualTo(AllocationStatus.INCOMING);
        // Lô còn 0 sau đơn 1 → đơn 2 không gọi hold (không over-hold).
        verify(stockService, times(1)).hold(any());
    }

    @Test
    void releaseForOrder_releasesNetHeld() {
        when(stockLedgerRepository.findByRefTypeAndRefIdForAllocation("sales_order", 7L))
                .thenReturn(List.of(ledger(LedgerEntryType.HOLD, -5)));

        SalesOrder order = order(7L, SaleChannel.WEB, PaymentStatus.UNPAID, 5);
        int released = service.releaseForOrder(order, 1L, "hủy");

        assertThat(released).isEqualTo(5);
        assertThat(order.getAllocationStatus()).isEqualTo(AllocationStatus.NONE);
        assertThat(order.getHoldExpiresAt()).isNull();
        verify(stockService).release(any());
    }

    @Test
    void holdForOrder_alreadyHeld_isIdempotentAndReturnsExistingTotal() {
        when(stockLedgerRepository.findByRefTypeAndRefIdForAllocation("sales_order", 7L))
                .thenReturn(List.of(ledger(LedgerEntryType.HOLD, -5)));

        SalesOrder order = order(7L, SaleChannel.WEB, PaymentStatus.UNPAID, 5);
        int held = service.holdForOrder(order, 1L, true);

        assertThat(held).isEqualTo(5);
        verify(stockRepository, never()).findFefoCandidates(any(), any());
        verify(stockService, never()).hold(any());
        verify(salesOrderRepository, never()).save(any());
    }

    @Test
    void holdForOrder_noAllowOutstanding_fullStock_holdsFullAndSetsFull() {
        when(stockLedgerRepository.findByRefTypeAndRefIdForAllocation("sales_order", 7L))
                .thenReturn(List.of());
        when(stockRepository.findFefoCandidates(eq(1L), any(LocalDate.class)))
                .thenReturn(List.of(stockRow));
        when(stockRepository.findById(50L)).thenReturn(Optional.of(stockRow));
        when(appConfigService.salesUnpaidHoldHours()).thenReturn(24);

        SalesOrder order = order(7L, SaleChannel.COUNTER, PaymentStatus.UNPAID, 5);
        int held = service.holdForOrder(order, 1L, false);

        assertThat(held).isEqualTo(5);
        assertThat(order.getAllocationStatus()).isEqualTo(AllocationStatus.FULL);
        assertThat(order.getLines().get(0).getOutstandingQty()).isZero();
        // Inter3 T6: Sales unpaid giữ theo giờ (24h), không còn vô hạn.
        assertThat(order.getHoldExpiresAt()).isEqualTo(Instant.parse("2026-11-10T10:00:00Z"));
        verify(stockService).hold(any());
        verify(salesOrderRepository).save(order);
    }

    @Test
    void releaseForOrder_noHolds_returnsZeroAndDoesNotCallStockService() {
        when(stockLedgerRepository.findByRefTypeAndRefIdForAllocation("sales_order", 7L))
                .thenReturn(List.of());

        SalesOrder order = order(7L, SaleChannel.WEB, PaymentStatus.UNPAID, 5);
        int released = service.releaseForOrder(order, 1L, "hủy");

        assertThat(released).isZero();
        assertThat(order.getAllocationStatus()).isEqualTo(AllocationStatus.NONE);
        verify(stockService, never()).release(any());
    }

    @Test
    void releaseForOrder_whenStockHeldInsufficient_propagatesConflict() {
        when(stockLedgerRepository.findByRefTypeAndRefIdForAllocation("sales_order", 7L))
                .thenReturn(List.of(ledger(LedgerEntryType.HOLD, -5)));
        when(stockService.release(any())).thenThrow(ApiException.conflict("Không đủ tồn đang giữ"));

        SalesOrder order = order(7L, SaleChannel.WEB, PaymentStatus.UNPAID, 5);

        assertThatThrownBy(() -> service.releaseForOrder(order, 1L, "hủy"))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.getStatus().value()).isEqualTo(409);
                    assertThat(api.getMessage()).isEqualTo("Không đủ tồn đang giữ");
                });
        verify(salesOrderRepository, never()).save(any());
    }

    @Test
    void issueOutHeldForOrder_isIdempotent() {
        when(stockLedgerRepository.findByRefTypeAndRefIdForAllocation("sales_order", 7L))
                .thenReturn(List.of(
                        ledger(LedgerEntryType.HOLD, -5),
                        ledger(LedgerEntryType.OUT, -5)));
        when(salesOrderLineRepository.sumOutstandingByOrderId(7L)).thenReturn(0);

        SalesOrder order = order(7L, SaleChannel.COUNTER, PaymentStatus.PAID, 5);
        int first = service.issueOutHeldForOrder(order, 1L);
        assertThat(first).isZero();
        verify(stockService, never()).issueHeldOut(any());
    }

    @Test
    void issueOutHeldForOrder_outsHeldLots() {
        when(stockLedgerRepository.findByRefTypeAndRefIdForAllocation("sales_order", 7L))
                .thenReturn(List.of(ledger(LedgerEntryType.HOLD, -5)));
        when(salesOrderLineRepository.sumOutstandingByOrderId(7L)).thenReturn(0);
        when(costingService.currentFinishedAvgUnitCost(1L))
                .thenReturn(Optional.of(new BigDecimal("15000.00")));

        SalesOrder order = order(7L, SaleChannel.COUNTER, PaymentStatus.PAID, 5);
        when(salesOrderRepository.findWithDetailsById(7L)).thenReturn(Optional.of(order));
        int issued = service.issueOutHeldForOrder(order, 1L);

        assertThat(issued).isEqualTo(5);
        assertThat(order.getAllocationStatus()).isEqualTo(AllocationStatus.FULL);
        // Ưu tiên BQ chạy, không lấy giá lô 12000.
        assertThat(order.getLines().get(0).getUnitCost()).isEqualByComparingTo("15000.00");
        verify(stockService).issueHeldOut(any());
    }

    @Test
    void issueOutHeldForOrder_weightedAverageUnitCostAcrossLots() {
        Lot lotB = new Lot();
        setId(lotB, 11L);
        lotB.setLotCode("LOT-B");
        lotB.setVariant(variant);
        lotB.setUnitCost(new BigDecimal("8000.00"));
        lot.setUnitCost(new BigDecimal("12000.00"));

        when(stockLedgerRepository.findByRefTypeAndRefIdForAllocation("sales_order", 7L))
                .thenReturn(List.of(
                        ledger(LedgerEntryType.HOLD, -2),
                        ledger(lotB, location, LedgerEntryType.HOLD, -2)));
        when(salesOrderLineRepository.sumOutstandingByOrderId(7L)).thenReturn(0);
        when(lotRepository.findById(10L)).thenReturn(Optional.of(lot));
        when(lotRepository.findById(11L)).thenReturn(Optional.of(lotB));

        SalesOrder order = order(7L, SaleChannel.COUNTER, PaymentStatus.PAID, 4);
        when(salesOrderRepository.findWithDetailsById(7L)).thenReturn(Optional.of(order));

        int issued = service.issueOutHeldForOrder(order, 1L);

        assertThat(issued).isEqualTo(4);
        // (2*12000 + 2*8000) / 4 = 10000
        assertThat(order.getLines().get(0).getUnitCost()).isEqualByComparingTo("10000.00");
        verify(stockService, times(2)).issueHeldOut(any());
    }

    @Test
    void allocateOutstandingAfterReceipt_holdsPaidOutstanding() {
        // Đơn 3 khay, đã hold 0, còn outstanding 3 — sau nhập đủ → FULL.
        SalesOrder order = order(7L, SaleChannel.COUNTER, PaymentStatus.PAID, 3);
        SalesOrderLine line = order.getLines().get(0);
        line.setOutstandingQty(3);
        when(salesOrderLineRepository.findOutstandingPaidLines()).thenReturn(List.of(line));
        when(salesOrderRepository.findWithDetailsById(7L)).thenReturn(Optional.of(order));
        when(stockRepository.findFefoCandidates(eq(1L), any(LocalDate.class))).thenReturn(List.of(stockRow));
        when(stockRepository.findById(50L)).thenReturn(Optional.of(stockRow));
        when(stockLedgerRepository.findByRefTypeAndRefIdForAllocation("sales_order", 7L))
                .thenReturn(List.of(ledger(LedgerEntryType.HOLD, -3)));
        when(salesOrderLineRepository.sumOutstandingByOrderId(7L)).thenReturn(0);

        int total = service.allocateOutstandingAfterReceipt(1L);

        assertThat(total).isEqualTo(3);
        assertThat(line.getOutstandingQty()).isZero();
        assertThat(order.getAllocationStatus()).isEqualTo(AllocationStatus.FULL);
        verify(stockService).hold(any());
        verify(salesOrderRepository).save(order);
    }

    @Test
    void releaseExpiredHolds_unpaidReleases_paidSkips() {
        SalesOrder unpaid = order(1L, SaleChannel.WEB, PaymentStatus.UNPAID, 5);
        unpaid.setHoldExpiresAt(Instant.parse("2026-11-09T09:00:00Z"));
        SalesOrder paid = order(2L, SaleChannel.WEB, PaymentStatus.PAID, 5);
        paid.setHoldExpiresAt(Instant.parse("2026-11-09T09:00:00Z"));

        when(salesOrderRepository.findExpiredHolds(Instant.parse("2026-11-09T10:00:00Z")))
                .thenReturn(List.of(unpaid, paid));
        when(salesOrderRepository.findWithDetailsById(1L)).thenReturn(Optional.of(unpaid));
        when(stockLedgerRepository.findByRefTypeAndRefIdForAllocation("sales_order", 1L))
                .thenReturn(List.of(ledger(LedgerEntryType.HOLD, -5)));
        when(appConfigService.paymentHoldMinutes()).thenReturn(15);

        int count = service.releaseExpiredHolds();

        assertThat(count).isEqualTo(1);
        assertThat(paid.getHoldExpiresAt()).isNull();
        verify(stockService, times(1)).release(any());
        verify(salesOrderRepository, never()).findWithDetailsById(2L);
    }

    @Test
    void holdForOrder_webOrder_onlyLotsWithMinShelfLife() {
        when(stockLedgerRepository.findByRefTypeAndRefIdForAllocation("sales_order", 7L))
                .thenReturn(List.of());
        when(appConfigService.onlineMinShelfLifeDays()).thenReturn(15);
        when(stockRepository.findFefoCandidates(1L, LocalDate.of(2026, 11, 24)))
                .thenReturn(List.of(stockRow));
        when(stockRepository.findById(50L)).thenReturn(Optional.of(stockRow));

        SalesOrder order = order(7L, SaleChannel.WEB, PaymentStatus.UNPAID, 5);
        assertThat(service.holdForOrder(order, 1L, true)).isEqualTo(5);
        verify(stockRepository).findFefoCandidates(1L, LocalDate.of(2026, 11, 24));
    }

    @Test
    void holdForOrder_counterOrder_alsoUsesMinShelfLife() {
        when(appConfigService.onlineMinShelfLifeDays()).thenReturn(15);
        when(stockLedgerRepository.findByRefTypeAndRefIdForAllocation("sales_order", 7L))
                .thenReturn(List.of());
        when(stockRepository.findFefoCandidates(1L, LocalDate.of(2026, 11, 24)))
                .thenReturn(List.of(stockRow));
        when(stockRepository.findById(50L)).thenReturn(Optional.of(stockRow));
        when(appConfigService.salesUnpaidHoldHours()).thenReturn(24);

        SalesOrder order = order(7L, SaleChannel.COUNTER, PaymentStatus.UNPAID, 5);
        assertThat(service.holdForOrder(order, 1L, true)).isEqualTo(5);
        verify(stockRepository).findFefoCandidates(1L, LocalDate.of(2026, 11, 24));
    }

    @Test
    void ensureHeldLotsMeetShelfLife_swapsShortDatedLotToEligibleLot() {
        lot.setExpDate(LocalDate.of(2026, 11, 18));
        Stock goodRow = goodStockRow(5);
        SalesOrder order = order(7L, SaleChannel.WEB, PaymentStatus.PAID, 5);
        when(appConfigService.onlineMinShelfLifeDays()).thenReturn(15);
        when(stockLedgerRepository.findByRefTypeAndRefIdForAllocation("sales_order", 7L))
                .thenReturn(List.of(ledger(LedgerEntryType.HOLD, -5)));
        when(lotRepository.findById(10L)).thenReturn(Optional.of(lot));
        when(stockRepository.findFefoCandidates(1L, LocalDate.of(2026, 11, 24)))
                .thenReturn(List.of(goodRow));
        when(stockRepository.findById(51L)).thenReturn(Optional.of(goodRow));
        when(salesOrderRepository.findWithDetailsById(7L)).thenReturn(Optional.of(order));

        int shortage = service.ensureHeldLotsMeetShelfLife(order, LocalDate.of(2026, 11, 9), 1L);

        assertThat(shortage).isZero();
        ArgumentCaptor<StockMutation> released = ArgumentCaptor.forClass(StockMutation.class);
        verify(stockService).release(released.capture());
        assertThat(released.getValue().lotId()).isEqualTo(10L);
        assertThat(released.getValue().qty()).isEqualTo(5);
        ArgumentCaptor<StockMutation> held = ArgumentCaptor.forClass(StockMutation.class);
        verify(stockService).hold(held.capture());
        assertThat(held.getValue().lotId()).isEqualTo(11L);
        assertThat(held.getValue().qty()).isEqualTo(5);
    }

    @Test
    void ensureHeldLotsMeetShelfLife_noEligibleLot_reportsShortage() {
        lot.setExpDate(LocalDate.of(2026, 11, 18));
        SalesOrder order = order(7L, SaleChannel.WEB, PaymentStatus.PAID, 5);
        when(appConfigService.onlineMinShelfLifeDays()).thenReturn(15);
        when(stockLedgerRepository.findByRefTypeAndRefIdForAllocation("sales_order", 7L))
                .thenReturn(List.of(ledger(LedgerEntryType.HOLD, -5)));
        when(lotRepository.findById(10L)).thenReturn(Optional.of(lot));
        when(stockRepository.findFefoCandidates(1L, LocalDate.of(2026, 11, 24))).thenReturn(List.of());
        when(salesOrderRepository.findWithDetailsById(7L)).thenReturn(Optional.of(order));

        int shortage = service.ensureHeldLotsMeetShelfLife(order, LocalDate.of(2026, 11, 9), 1L);

        assertThat(shortage).isEqualTo(5);
        verify(stockService).release(any());
        verify(stockService, never()).hold(any());
    }

    @Test
    void ensureHeldLotsMeetShelfLife_baseDateIsDeliveryDate() {
        // HSD 01/12 đủ 15 ngày tính từ 09/11 nhưng không đủ tính từ ngày giao 20/11.
        SalesOrder order = order(7L, SaleChannel.WEB, PaymentStatus.PAID, 5);
        when(appConfigService.onlineMinShelfLifeDays()).thenReturn(15);
        when(stockLedgerRepository.findByRefTypeAndRefIdForAllocation("sales_order", 7L))
                .thenReturn(List.of(ledger(LedgerEntryType.HOLD, -5)));
        when(lotRepository.findById(10L)).thenReturn(Optional.of(lot));
        when(stockRepository.findFefoCandidates(1L, LocalDate.of(2026, 12, 5))).thenReturn(List.of());
        when(salesOrderRepository.findWithDetailsById(7L)).thenReturn(Optional.of(order));

        assertThat(service.ensureHeldLotsMeetShelfLife(order, LocalDate.of(2026, 11, 9), 1L)).isZero();
        assertThat(service.ensureHeldLotsMeetShelfLife(order, LocalDate.of(2026, 11, 20), 1L)).isEqualTo(5);
    }

    @Test
    void ensureHeldLotsMeetShelfLife_counterOrder_alsoRequiresMinShelfLife() {
        lot.setExpDate(LocalDate.of(2026, 11, 10));
        SalesOrder order = order(7L, SaleChannel.COUNTER, PaymentStatus.PAID, 5);
        when(appConfigService.onlineMinShelfLifeDays()).thenReturn(15);
        when(stockLedgerRepository.findByRefTypeAndRefIdForAllocation("sales_order", 7L))
                .thenReturn(List.of(ledger(LedgerEntryType.HOLD, -5)));
        when(lotRepository.findById(10L)).thenReturn(Optional.of(lot));
        when(stockRepository.findFefoCandidates(1L, LocalDate.of(2026, 11, 24))).thenReturn(List.of());
        when(salesOrderRepository.findWithDetailsById(7L)).thenReturn(Optional.of(order));

        assertThat(service.ensureHeldLotsMeetShelfLife(order, LocalDate.of(2026, 11, 9), 1L)).isEqualTo(5);
        verify(stockService).release(any());
    }

    @Test
    void issueOutHeldForOrder_webOrderWithoutEligibleLot_throws409AndDoesNotIssue() {
        lot.setExpDate(LocalDate.of(2026, 11, 18));
        SalesOrder order = order(7L, SaleChannel.WEB, PaymentStatus.PAID, 5);
        when(appConfigService.onlineMinShelfLifeDays()).thenReturn(15);
        when(stockLedgerRepository.findByRefTypeAndRefIdForAllocation("sales_order", 7L))
                .thenReturn(List.of(ledger(LedgerEntryType.HOLD, -5)));
        when(lotRepository.findById(10L)).thenReturn(Optional.of(lot));
        when(stockRepository.findFefoCandidates(1L, LocalDate.of(2026, 11, 24))).thenReturn(List.of());
        when(salesOrderRepository.findWithDetailsById(7L)).thenReturn(Optional.of(order));

        assertThatThrownBy(() -> service.issueOutHeldForOrder(order, 1L))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.getStatus().value()).isEqualTo(409);
                    assertThat(api.getMessage()).contains("15 ngày HSD");
                });
        verify(stockService, never()).issueHeldOut(any());
    }

    private Stock goodStockRow(int qtyAvailable) {
        Lot goodLot = new Lot();
        setId(goodLot, 11L);
        goodLot.setLotCode("LOT-B");
        goodLot.setVariant(variant);
        goodLot.setExpDate(LocalDate.of(2026, 12, 31));
        Stock row = new Stock();
        setId(row, 51L);
        row.setVariant(variant);
        row.setLot(goodLot);
        row.setLocation(location);
        row.setQtyAvailable(qtyAvailable);
        row.setQtyHeld(0);
        return row;
    }

    private StockLedger ledger(LedgerEntryType type, int qtyDelta) {
        return ledger(lot, location, type, qtyDelta);
    }

    private StockLedger ledger(Lot lotRow, Location loc, LedgerEntryType type, int qtyDelta) {
        StockLedger entry = new StockLedger();
        entry.setEntryType(type);
        entry.setQtyDelta(qtyDelta);
        entry.setVariant(variant);
        entry.setLot(lotRow);
        entry.setLocation(loc);
        return entry;
    }

    private SalesOrder order(long id, SaleChannel channel, PaymentStatus pay, int qtyKhay) {
        SalesOrder order = new SalesOrder();
        setId(order, id);
        order.setCode("SO-" + id);
        order.setChannel(channel);
        order.setPaymentStatus(pay);
        order.setOrderType(OrderType.RETAIL);
        order.setState(OrderState.CONFIRMED);
        order.setAllocationStatus(AllocationStatus.NONE);
        order.setSubtotal(BigDecimal.TEN);
        order.setDiscountTotal(BigDecimal.ZERO);
        order.setShippingFee(BigDecimal.ZERO);
        order.setTotal(BigDecimal.TEN);
        order.setPlacedAt(Instant.now(clock));
        SalesOrderLine line = new SalesOrderLine();
        line.setVariant(variant);
        line.setUnit(SellUnit.PACK);
        line.setQty(qtyKhay);
        line.setQtyKhay(qtyKhay);
        line.setUnitPrice(BigDecimal.ONE);
        line.setLineTotal(BigDecimal.valueOf(qtyKhay));
        line.setOutstandingQty(0);
        order.addLine(line);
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
