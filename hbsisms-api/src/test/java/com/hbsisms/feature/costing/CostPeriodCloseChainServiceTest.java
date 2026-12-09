package com.hbsisms.feature.costing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.hbsisms.feature.catalog.ProductVariant;
import com.hbsisms.feature.inventory.GoodsReceiptLineRepository;
import com.hbsisms.feature.inventory.LotRepository;
import com.hbsisms.feature.inventory.RawMaterial;
import com.hbsisms.feature.inventory.StockLedgerRepository;
import com.hbsisms.feature.production.MaterialIssue;
import com.hbsisms.feature.production.MaterialIssueLine;
import com.hbsisms.feature.production.MaterialIssueLineRepository;
import com.hbsisms.feature.production.ProductionLeftoverRepository;
import com.hbsisms.feature.production.ProductionOrder;
import com.hbsisms.feature.production.ProductionOrderRepository;
import com.hbsisms.feature.production.ProductionOrderStatus;
import com.hbsisms.feature.sales.SalesOrderLine;
import com.hbsisms.feature.sales.SalesOrderLineRepository;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class CostPeriodCloseChainServiceTest {

    @Mock
    private ProductionOrderRepository productionOrderRepository;
    @Mock
    private MaterialIssueLineRepository materialIssueLineRepository;
    @Mock
    private ProductionLeftoverRepository leftoverRepository;
    @Mock
    private ProductionOverheadMonthRepository overheadMonthRepository;
    @Mock
    private GoodsReceiptLineRepository goodsReceiptLineRepository;
    @Mock
    private LotRepository lotRepository;
    @Mock
    private StockLedgerRepository stockLedgerRepository;
    @Mock
    private SalesOrderLineRepository salesOrderLineRepository;
    @Mock
    private CostRunningWacService runningWacService;

    private CostPeriodCloseChainService service;

    @BeforeEach
    void setUp() {
        service = new CostPeriodCloseChainService(
                productionOrderRepository,
                materialIssueLineRepository,
                leftoverRepository,
                overheadMonthRepository,
                goodsReceiptLineRepository,
                lotRepository,
                stockLedgerRepository,
                salesOrderLineRepository,
                runningWacService);
    }

    @Test
    void applyAfterFinalize_allocatesOverheadByKg_remainderToMaxKgOrder() {
        CostPeriod period = new CostPeriod();
        ReflectionTestUtils.setField(period, "id", 9L);
        period.setPeriodStart(LocalDate.of(2026, 11, 1));

        CostItemBalance raw = new CostItemBalance();
        raw.setItemType(CostItemType.RAW_MATERIAL);
        raw.setItemId(1L);
        raw.setAvgUnitCost(new BigDecimal("10000.00"));
        raw.setClosingQty(BigDecimal.ZERO);
        raw.setClosingValue(BigDecimal.ZERO);

        MaterialIssue issueHeavy = new MaterialIssue();
        ReflectionTestUtils.setField(issueHeavy, "id", 501L);
        MaterialIssue issueLight = new MaterialIssue();
        ReflectionTestUtils.setField(issueLight, "id", 502L);

        ProductionOrder heavy = order(1L, "LSX-H", new BigDecimal("10"), 7L, issueHeavy);
        ProductionOrder light = order(2L, "LSX-L", new BigDecimal("5"), 8L, issueLight);

        RawMaterial material = new RawMaterial();
        ReflectionTestUtils.setField(material, "id", 1L);

        when(productionOrderRepository.findCompletedWithFinishedDateBetween(
                        LocalDate.of(2026, 10, 25), LocalDate.of(2026, 11, 24)))
                .thenReturn(List.of(heavy, light));
        when(materialIssueLineRepository.findByMaterialIssue_IdOrderBySortOrderAscIdAsc(501L))
                .thenReturn(List.of(issueLine(material, new BigDecimal("80"))));
        when(materialIssueLineRepository.findByMaterialIssue_IdOrderBySortOrderAscIdAsc(502L))
                .thenReturn(List.of(issueLine(material, new BigDecimal("20"))));
        when(leftoverRepository.findByProductionOrder_IdOrderByIdAsc(any())).thenReturn(List.of());

        ProductionOverheadMonth month = new ProductionOverheadMonth();
        ProductionOverheadLine ohLine = new ProductionOverheadLine();
        ohLine.setAmount(new BigDecimal("300.00"));
        month.getLines().add(ohLine);
        when(overheadMonthRepository.findWithLinesByYearMonth("2026-11")).thenReturn(Optional.of(month));
        when(stockLedgerRepository.findSalesOutBetween(any(), any())).thenReturn(List.of());

        CostPeriodCloseChainService.CloseChainStats stats = service.applyAfterFinalize(period, List.of(raw));

        assertThat(stats.orders()).isEqualTo(2);
        assertThat(stats.overheadTotal()).isEqualByComparingTo("300.00");
        // light: 300 * 20/100 = 60; heavy gets remainder 240
        assertThat(light.getOverheadAllocated()).isEqualByComparingTo("60.00");
        assertThat(heavy.getOverheadAllocated()).isEqualByComparingTo("240.00");
        assertThat(heavy.getMaterialCostFinal()).isEqualByComparingTo("800000.00");
        assertThat(light.getMaterialCostFinal()).isEqualByComparingTo("200000.00");
        // (800000+240)/10 = 80024
        assertThat(heavy.getUnitCostFinal()).isEqualByComparingTo("80024.00");
        assertThat(heavy.getCostClosedPeriodId()).isEqualTo(9L);
        assertThat(light.getCostClosedPeriodId()).isEqualTo(9L);
        verify(productionOrderRepository).saveAll(anyList());
        verify(runningWacService)
                .replaceSnapshot(
                        eq(CostItemType.RAW_MATERIAL),
                        eq(1L),
                        any(),
                        any(),
                        eq(new BigDecimal("10000.00")));
        // Cách A: cửa sổ lệnh = chu kỳ 25→24, không phải 1→EOM tháng lịch
        verify(productionOrderRepository)
                .findCompletedWithFinishedDateBetween(
                        LocalDate.of(2026, 10, 25), LocalDate.of(2026, 11, 24));
        verify(productionOrderRepository, never())
                .findCompletedWithFinishedDateBetween(
                        LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30));
    }

    @Test
    void clearForReopen_clearsOrderFinalsAndSalesFinals() {
        ProductionOrder order = order(3L, "LSX-R", new BigDecimal("12"), 11L, null);
        order.setMaterialCostFinal(new BigDecimal("100"));
        order.setOverheadAllocated(new BigDecimal("20"));
        order.setUnitCostFinal(new BigDecimal("10"));
        order.setCostClosedPeriodId(5L);
        order.setFinishedReceipt(null);

        ProductVariant variant = order.getFinishedVariant();

        SalesOrderLine soLine = new SalesOrderLine();
        soLine.setFinalUnitCost(new BigDecimal("10"));
        soLine.setVariant(variant);

        when(productionOrderRepository.findByCostClosedPeriodId(5L)).thenReturn(List.of(order));
        when(salesOrderLineRepository.findByVariant_IdInAndFinalUnitCostIsNotNull(any()))
                .thenReturn(List.of(soLine));

        service.clearForReopen(5L);

        assertThat(order.getMaterialCostFinal()).isNull();
        assertThat(order.getOverheadAllocated()).isNull();
        assertThat(order.getUnitCostFinal()).isNull();
        assertThat(order.getCostClosedPeriodId()).isNull();
        assertThat(soLine.getFinalUnitCost()).isNull();
        verify(productionOrderRepository).saveAll(anyList());
        verify(salesOrderLineRepository).saveAll(anyList());
        verify(goodsReceiptLineRepository, never()).findByReceipt_IdOrderByLineNoAsc(any());
    }

    private static ProductionOrder order(
            Long id, String code, BigDecimal qty, Long variantId, MaterialIssue issue) {
        ProductionOrder o = new ProductionOrder();
        ReflectionTestUtils.setField(o, "id", id);
        o.setCode(code);
        o.setStatus(ProductionOrderStatus.COMPLETED);
        o.setActualQty(qty);
        o.setFinishedDate(LocalDate.of(2026, 11, 15));
        ProductVariant v = new ProductVariant();
        ReflectionTestUtils.setField(v, "id", variantId);
        o.setFinishedVariant(v);
        o.setMaterialIssue(issue);
        return o;
    }

    private static MaterialIssueLine issueLine(RawMaterial material, BigDecimal qty) {
        MaterialIssueLine line = new MaterialIssueLine();
        line.setRawMaterial(material);
        line.setQtyIssued(qty);
        line.setQtyRequired(qty);
        line.setSortOrder(1);
        return line;
    }
}
