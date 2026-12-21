package com.hbsisms.feature.costing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.hbsisms.feature.catalog.ProductVariant;
import com.hbsisms.feature.inventory.Lot;
import com.hbsisms.feature.inventory.RawMaterialLotRepository;
import com.hbsisms.feature.inventory.Stock;
import com.hbsisms.feature.inventory.StockRepository;
import java.math.BigDecimal;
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
class CostRunningWacServiceResyncTest {

    @Mock
    private CostRunningBalanceRepository runningRepository;
    @Mock
    private CostPeriodRepository periodRepository;
    @Mock
    private CostItemBalanceRepository balanceRepository;
    @Mock
    private RawMaterialLotRepository rawMaterialLotRepository;
    @Mock
    private StockRepository stockRepository;
    @Mock
    private CostMovementRepository movementRepository;

    private CostRunningWacService service;

    @BeforeEach
    void setUp() {
        service = new CostRunningWacService(
                runningRepository,
                periodRepository,
                balanceRepository,
                rawMaterialLotRepository,
                stockRepository,
                movementRepository);
    }

    @Test
    void resyncFromPhysicalLots_prefersFinalUnitCostAndReplacesRunning() {
        ProductVariant variant = new ProductVariant();
        ReflectionTestUtils.setField(variant, "id", 7L);

        Lot lot = new Lot();
        ReflectionTestUtils.setField(lot, "id", 1L);
        lot.setUnitCost(new BigDecimal("115000.00"));
        lot.setUnitCostFinal(new BigDecimal("52934.23"));

        Stock stock = new Stock();
        stock.setVariant(variant);
        stock.setLot(lot);
        stock.setQtyAvailable(10);
        stock.setQtyHeld(0);

        CostRunningBalance existing = CostRunningBalance.of(
                CostItemType.FINISHED, 7L, new BigDecimal("195"), new BigDecimal("33281788.80"));
        when(rawMaterialLotRepository.findAllUsableRemaining(any())).thenReturn(List.of());
        when(stockRepository.findAllWithDetails()).thenReturn(List.of(stock));
        when(runningRepository.findAllByOrderByItemTypeAscItemIdAsc()).thenReturn(List.of(existing));
        when(runningRepository.findForUpdate(eq(CostItemType.FINISHED), eq(7L)))
                .thenReturn(Optional.of(existing));

        int n = service.resyncFromPhysicalLots();

        assertThat(n).isGreaterThanOrEqualTo(1);
        ArgumentCaptor<CostRunningBalance> cap = ArgumentCaptor.forClass(CostRunningBalance.class);
        verify(runningRepository).save(cap.capture());
        CostRunningBalance saved = cap.getValue();
        assertThat(saved.getQtyOnHand()).isEqualByComparingTo("10");
        assertThat(saved.getInventoryValue()).isEqualByComparingTo("529342.30");
        assertThat(saved.getAvgUnitCost()).isEqualByComparingTo("52934.23");
    }

    @Test
    void resyncFromPhysicalLots_excludesExpiredRawLots() {
        var material = new com.hbsisms.feature.inventory.RawMaterial();
        ReflectionTestUtils.setField(material, "id", 3L);

        var usable = new com.hbsisms.feature.inventory.RawMaterialLot();
        ReflectionTestUtils.setField(usable, "id", 1L);
        usable.setRawMaterial(material);
        usable.setQtyRemaining(new BigDecimal("10"));
        usable.setUnitPrice(new BigDecimal("100"));
        usable.setExpDate(java.time.LocalDate.now(java.time.ZoneId.of("Asia/Ho_Chi_Minh")).plusDays(5));

        when(rawMaterialLotRepository.findAllUsableRemaining(any())).thenReturn(List.of(usable));
        when(stockRepository.findAllWithDetails()).thenReturn(List.of());
        when(runningRepository.findAllByOrderByItemTypeAscItemIdAsc()).thenReturn(List.of());
        CostRunningBalance row = CostRunningBalance.empty(CostItemType.RAW_MATERIAL, 3L);
        when(runningRepository.findForUpdate(eq(CostItemType.RAW_MATERIAL), eq(3L)))
                .thenReturn(Optional.of(row));

        service.resyncFromPhysicalLots();

        ArgumentCaptor<CostRunningBalance> cap = ArgumentCaptor.forClass(CostRunningBalance.class);
        verify(runningRepository).save(cap.capture());
        assertThat(cap.getValue().getQtyOnHand()).isEqualByComparingTo("10");
        assertThat(cap.getValue().getInventoryValue()).isEqualByComparingTo("1000.00");
        assertThat(cap.getValue().getAvgUnitCost()).isEqualByComparingTo("100.00");
        verify(rawMaterialLotRepository).findAllUsableRemaining(any());
    }

    @Test
    void replaceSnapshot_alignsLatestMovementWithRunningBalance() {
        CostRunningBalance row = CostRunningBalance.of(
                CostItemType.FINISHED, 9L, new BigDecimal("226"), new BigDecimal("14844358.00"));
        when(runningRepository.findForUpdate(eq(CostItemType.FINISHED), eq(9L)))
                .thenReturn(Optional.of(row));
        CostMovement latest = new CostMovement();
        latest.setAvgAfter(new BigDecimal("65683.00"));
        when(movementRepository.findFirstByItemTypeAndItemIdOrderByMovedAtDescIdDesc(CostItemType.FINISHED, 9L))
                .thenReturn(Optional.of(latest));

        service.replaceSnapshot(
                CostItemType.FINISHED, 9L, new BigDecimal("225"), new BigDecimal("14791403.00"), null);

        verify(movementRepository).save(latest);
        assertThat(latest.getAvgAfter()).isEqualByComparingTo(row.getAvgUnitCost());
        assertThat(latest.getQtyAfter()).isEqualByComparingTo("225");
        assertThat(latest.getValueAfter()).isEqualByComparingTo("14791403.00");
    }
}
