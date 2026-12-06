package com.hbsisms.feature.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.hbsisms.common.exception.ApiException;
import com.hbsisms.feature.costing.CostItemType;
import com.hbsisms.feature.costing.CostRunningBalance;
import com.hbsisms.feature.costing.CostRunningWacService;
import com.hbsisms.feature.costing.CostingMovementService;
import com.hbsisms.feature.inventory.dto.PurchasePriceApplyRequest;
import com.hbsisms.feature.inventory.dto.PurchasePriceApplyResponse;
import com.hbsisms.feature.inventory.dto.PurchasePriceAsOfResponse;
import com.hbsisms.feature.user.UserRepository;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class PurchasePriceServiceTest {

    @Mock
    private RawMaterialRepository rawMaterialRepository;
    @Mock
    private PurchasePriceHistoryRepository historyRepository;
    @Mock
    private CostingMovementService costingMovementService;
    @Mock
    private CostRunningWacService runningWacService;
    @Mock
    private UserRepository userRepository;

    private PurchasePriceService service;

    @BeforeEach
    void setUp() {
        service = new PurchasePriceService(
                rawMaterialRepository,
                historyRepository,
                costingMovementService,
                runningWacService,
                userRepository);
    }

    @Test
    void apply_closesPrevious_andRevaluesWhenStock() {
        RawMaterial raw = raw(1L, "NL-CA", "Cá thu");
        when(rawMaterialRepository.findById(1L)).thenReturn(Optional.of(raw));

        PurchasePriceHistory open = new PurchasePriceHistory();
        open.setRawMaterial(raw);
        open.setUnitPrice(new BigDecimal("80000.00"));
        open.setEffectiveFrom(LocalDate.of(2026, 1, 1));
        open.setEffectiveTo(null);
        ReflectionTestUtils.setField(open, "id", 10L);
        when(historyRepository.findFirstByRawMaterial_IdAndEffectiveToIsNullOrderByEffectiveFromDesc(1L))
                .thenReturn(Optional.of(open));
        when(historyRepository.save(any(PurchasePriceHistory.class))).thenAnswer(inv -> {
            PurchasePriceHistory h = inv.getArgument(0);
            if (h.getId() == null) {
                ReflectionTestUtils.setField(h, "id", 11L);
            }
            return h;
        });

        CostRunningBalance bal =
                CostRunningBalance.of(CostItemType.RAW_MATERIAL, 1L, new BigDecimal("60"), new BigDecimal("4800000"));
        when(runningWacService.findBalance(CostItemType.RAW_MATERIAL, 1L)).thenReturn(Optional.of(bal));
        when(costingMovementService.recordRevalue(
                        eq(CostItemType.RAW_MATERIAL),
                        eq(1L),
                        eq(new BigDecimal("90000.00")),
                        eq("purchase_price"),
                        eq(11L)))
                .thenReturn(new BigDecimal("600000.00"));
        when(runningWacService.currentAvgUnitCost(CostItemType.RAW_MATERIAL, 1L))
                .thenReturn(Optional.of(new BigDecimal("90000.00")));

        PurchasePriceApplyResponse res = service.apply(
                1L,
                new PurchasePriceApplyRequest(new BigDecimal("90000"), LocalDate.of(2026, 4, 1), "Tăng giá"),
                5L);

        assertThat(open.getEffectiveTo()).isEqualTo(LocalDate.of(2026, 3, 31));
        assertThat(res.revalued()).isTrue();
        assertThat(res.qtyOnHand()).isEqualByComparingTo("60");
        assertThat(res.previousAvgUnitCost()).isEqualByComparingTo("80000");
        assertThat(res.newAvgUnitCost()).isEqualByComparingTo("90000");
        assertThat(res.valueDelta()).isEqualByComparingTo("600000");
        assertThat(res.price().unitPrice()).isEqualByComparingTo("90000");
        assertThat(res.price().current()).isTrue();
    }

    @Test
    void apply_withoutStock_skipsRevalue() {
        RawMaterial raw = raw(2L, "NL-X", "X");
        when(rawMaterialRepository.findById(2L)).thenReturn(Optional.of(raw));
        when(historyRepository.findFirstByRawMaterial_IdAndEffectiveToIsNullOrderByEffectiveFromDesc(2L))
                .thenReturn(Optional.empty());
        when(historyRepository.save(any(PurchasePriceHistory.class))).thenAnswer(inv -> {
            PurchasePriceHistory h = inv.getArgument(0);
            ReflectionTestUtils.setField(h, "id", 20L);
            return h;
        });
        when(runningWacService.findBalance(CostItemType.RAW_MATERIAL, 2L)).thenReturn(Optional.empty());

        PurchasePriceApplyResponse res = service.apply(
                2L,
                new PurchasePriceApplyRequest(new BigDecimal("10000"), LocalDate.of(2026, 5, 1), null),
                null);

        assertThat(res.revalued()).isFalse();
        verify(costingMovementService, never()).recordRevalue(any(), any(), any(), any(), any());
    }

    @Test
    void asOf_returnsCoveringPrice() {
        when(rawMaterialRepository.findById(1L)).thenReturn(Optional.of(raw(1L, "NL-CA", "Cá")));
        PurchasePriceHistory hit = new PurchasePriceHistory();
        hit.setUnitPrice(new BigDecimal("85000"));
        ReflectionTestUtils.setField(hit, "id", 3L);
        when(historyRepository.findCoveringAsOf(1L, LocalDate.of(2026, 3, 15)))
                .thenReturn(List.of(hit));

        PurchasePriceAsOfResponse res = service.asOf(1L, LocalDate.of(2026, 3, 15));

        assertThat(res.found()).isTrue();
        assertThat(res.unitPrice()).isEqualByComparingTo("85000");
        assertThat(res.historyId()).isEqualTo(3L);
    }

    @Test
    void apply_rejectsUnknownRaw() {
        when(rawMaterialRepository.findById(99L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.apply(
                        99L,
                        new PurchasePriceApplyRequest(new BigDecimal("1"), LocalDate.now(), null),
                        null))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getStatus())
                .isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void apply_rejectsEffectiveBeforeOpenFrom() {
        RawMaterial raw = raw(1L, "NL-CA", "Cá");
        when(rawMaterialRepository.findById(1L)).thenReturn(Optional.of(raw));
        PurchasePriceHistory open = new PurchasePriceHistory();
        open.setRawMaterial(raw);
        open.setUnitPrice(new BigDecimal("80000"));
        open.setEffectiveFrom(LocalDate.of(2026, 4, 1));
        when(historyRepository.findFirstByRawMaterial_IdAndEffectiveToIsNullOrderByEffectiveFromDesc(1L))
                .thenReturn(Optional.of(open));

        assertThatThrownBy(() -> service.apply(
                        1L,
                        new PurchasePriceApplyRequest(new BigDecimal("90000"), LocalDate.of(2026, 3, 1), null),
                        null))
                .isInstanceOf(ApiException.class);
        verify(historyRepository, never()).save(any());
    }

    private static RawMaterial raw(Long id, String code, String name) {
        RawMaterial m = new RawMaterial();
        ReflectionTestUtils.setField(m, "id", id);
        m.setCode(code);
        m.setName(name);
        m.setUnit("kg");
        return m;
    }
}
