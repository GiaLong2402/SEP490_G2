package com.hbsisms.feature.costing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class CostingMovementServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-23T03:00:00Z");

    @Mock
    private CostPeriodRepository periodRepository;
    @Mock
    private CostItemBalanceRepository balanceRepository;
    @Mock
    private CostRunningWacService runningWacService;
    @Mock
    private CostMovementRepository movementRepository;

    private CostingMovementService service;

    @BeforeEach
    void setUp() {
        service = new CostingMovementService(
                periodRepository,
                balanceRepository,
                runningWacService,
                movementRepository,
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void inbound_withoutOpenPeriod_stillUpdatesRunning_andWritesHistory() {
        when(periodRepository.findByStatus(CostPeriodStatus.OPEN)).thenReturn(Optional.empty());
        CostRunningBalance after = CostRunningBalance.of(
                CostItemType.FINISHED, 9L, new BigDecimal("6"), new BigDecimal("376938.24"));
        when(runningWacService.findBalance(CostItemType.FINISHED, 9L)).thenReturn(Optional.of(after));

        service.recordInbound(
                CostItemType.FINISHED, 9L, new BigDecimal("6"), new BigDecimal("62823.04"), "receipt", 1L);

        verify(runningWacService)
                .applyInbound(
                        eq(CostItemType.FINISHED),
                        eq(9L),
                        eq(new BigDecimal("6")),
                        eq(new BigDecimal("62823.04")));
        verify(balanceRepository, never()).save(any());
        ArgumentCaptor<CostMovement> mov = ArgumentCaptor.forClass(CostMovement.class);
        verify(movementRepository).save(mov.capture());
        assertThat(mov.getValue().getDirection()).isEqualTo(CostMovementDirection.IN);
        assertThat(mov.getValue().getPeriodId()).isNull();
        assertThat(mov.getValue().getAvgAfter()).isEqualByComparingTo(after.getAvgUnitCost());
    }

    @Test
    void outbound_withoutOpenPeriod_stillUpdatesRunning_andWritesHistory() {
        when(periodRepository.findByStatus(CostPeriodStatus.OPEN)).thenReturn(Optional.empty());
        when(runningWacService.applyOutbound(CostItemType.RAW_MATERIAL, 3L, new BigDecimal("2")))
                .thenReturn(new BigDecimal("50000"));
        CostRunningBalance after =
                CostRunningBalance.of(CostItemType.RAW_MATERIAL, 3L, new BigDecimal("8"), new BigDecimal("400000"));
        when(runningWacService.findBalance(CostItemType.RAW_MATERIAL, 3L)).thenReturn(Optional.of(after));

        service.recordOutbound(CostItemType.RAW_MATERIAL, 3L, new BigDecimal("2"), "issue", 7L);

        verify(runningWacService).applyOutbound(CostItemType.RAW_MATERIAL, 3L, new BigDecimal("2"));
        verify(balanceRepository, never()).save(any());
        ArgumentCaptor<CostMovement> mov = ArgumentCaptor.forClass(CostMovement.class);
        verify(movementRepository).save(mov.capture());
        assertThat(mov.getValue().getDirection()).isEqualTo(CostMovementDirection.OUT);
        assertThat(mov.getValue().getUnitCost()).isEqualByComparingTo("50000");
        assertThat(mov.getValue().getRefId()).isEqualTo(7L);
    }

    @Test
    void outbound_withOpenPeriod_shortClosing_skipsNegativeMirror() {
        CostPeriod period = new CostPeriod();
        period.setStatus(CostPeriodStatus.OPEN);
        setId(period, 100L);
        when(periodRepository.findByStatus(CostPeriodStatus.OPEN)).thenReturn(Optional.of(period));
        when(runningWacService.applyOutbound(CostItemType.RAW_MATERIAL, 3L, new BigDecimal("10")))
                .thenReturn(new BigDecimal("50000"));
        when(runningWacService.findBalance(CostItemType.RAW_MATERIAL, 3L))
                .thenReturn(Optional.of(CostRunningBalance.empty(CostItemType.RAW_MATERIAL, 3L)));

        CostItemBalance row =
                CostItemBalance.opening(period, CostItemType.RAW_MATERIAL, 3L, BigDecimal.ZERO, BigDecimal.ZERO);
        setId(row, 55L);
        when(balanceRepository.findForUpdate(100L, CostItemType.RAW_MATERIAL, 3L))
                .thenReturn(Optional.of(row));

        service.recordOutbound(CostItemType.RAW_MATERIAL, 3L, new BigDecimal("10"), "issue", 7L);

        verify(runningWacService).applyOutbound(CostItemType.RAW_MATERIAL, 3L, new BigDecimal("10"));
        verify(balanceRepository, never()).save(any());
        assertThat(row.getClosingQty()).isEqualByComparingTo("0");
        verify(movementRepository).save(any(CostMovement.class));
    }

    @Test
    void revalue_withoutOpenPeriod_updatesRunning_andWritesAdjust() {
        when(periodRepository.findByStatus(CostPeriodStatus.OPEN)).thenReturn(Optional.empty());
        CostRunningBalance before =
                CostRunningBalance.of(CostItemType.RAW_MATERIAL, 3L, new BigDecimal("60"), new BigDecimal("4800000"));
        CostRunningBalance after =
                CostRunningBalance.of(CostItemType.RAW_MATERIAL, 3L, new BigDecimal("60"), new BigDecimal("5400000"));
        when(runningWacService.findBalance(CostItemType.RAW_MATERIAL, 3L))
                .thenReturn(Optional.of(before), Optional.of(after));
        when(runningWacService.revalueTo(CostItemType.RAW_MATERIAL, 3L, new BigDecimal("90000")))
                .thenReturn(new BigDecimal("600000.00"));

        BigDecimal delta = service.recordRevalue(
                CostItemType.RAW_MATERIAL, 3L, new BigDecimal("90000"), "purchase_price", 11L);

        assertThat(delta).isEqualByComparingTo("600000");
        verify(balanceRepository, never()).save(any());
        ArgumentCaptor<CostMovement> mov = ArgumentCaptor.forClass(CostMovement.class);
        verify(movementRepository).save(mov.capture());
        assertThat(mov.getValue().getDirection()).isEqualTo(CostMovementDirection.ADJUST);
        assertThat(mov.getValue().getQty()).isEqualByComparingTo("0");
        assertThat(mov.getValue().getValue()).isEqualByComparingTo("600000");
        assertThat(mov.getValue().getRefType()).isEqualTo("purchase_price");
        assertThat(mov.getValue().getPeriodId()).isNull();
    }

    @Test
    void revalue_withOpenPeriod_mirrorsClosingValue() {
        CostPeriod period = new CostPeriod();
        period.setStatus(CostPeriodStatus.OPEN);
        setId(period, 100L);
        when(periodRepository.findByStatus(CostPeriodStatus.OPEN)).thenReturn(Optional.of(period));
        CostRunningBalance before =
                CostRunningBalance.of(CostItemType.RAW_MATERIAL, 3L, new BigDecimal("10"), new BigDecimal("800000"));
        CostRunningBalance after =
                CostRunningBalance.of(CostItemType.RAW_MATERIAL, 3L, new BigDecimal("10"), new BigDecimal("900000"));
        when(runningWacService.findBalance(CostItemType.RAW_MATERIAL, 3L))
                .thenReturn(Optional.of(before), Optional.of(after));
        when(runningWacService.revalueTo(CostItemType.RAW_MATERIAL, 3L, new BigDecimal("90000")))
                .thenReturn(new BigDecimal("100000.00"));

        CostItemBalance row = CostItemBalance.opening(
                period, CostItemType.RAW_MATERIAL, 3L, new BigDecimal("10"), new BigDecimal("800000"));
        setId(row, 55L);
        when(balanceRepository.findForUpdate(100L, CostItemType.RAW_MATERIAL, 3L)).thenReturn(Optional.of(row));
        when(balanceRepository.save(any(CostItemBalance.class))).thenAnswer(inv -> inv.getArgument(0));

        service.recordRevalue(CostItemType.RAW_MATERIAL, 3L, new BigDecimal("90000"), "purchase_price", 12L);

        ArgumentCaptor<CostItemBalance> cap = ArgumentCaptor.forClass(CostItemBalance.class);
        verify(balanceRepository).save(cap.capture());
        assertThat(cap.getValue().getClosingQty()).isEqualByComparingTo("10");
        assertThat(cap.getValue().getClosingValue()).isEqualByComparingTo("900000");
        ArgumentCaptor<CostMovement> mov = ArgumentCaptor.forClass(CostMovement.class);
        verify(movementRepository).save(mov.capture());
        assertThat(mov.getValue().getDirection()).isEqualTo(CostMovementDirection.ADJUST);
        assertThat(mov.getValue().getPeriodId()).isEqualTo(100L);
    }

    @Test
    void inbound_withOpenPeriod_mirrorsBalance() {
        CostPeriod period = new CostPeriod();
        period.setStatus(CostPeriodStatus.OPEN);
        setId(period, 100L);
        when(periodRepository.findByStatus(CostPeriodStatus.OPEN)).thenReturn(Optional.of(period));
        when(runningWacService.findBalance(CostItemType.FINISHED, 9L))
                .thenReturn(Optional.of(
                        CostRunningBalance.of(CostItemType.FINISHED, 9L, new BigDecimal("6"), new BigDecimal("600"))));

        AtomicReference<CostItemBalance> stored = new AtomicReference<>();
        when(balanceRepository.findForUpdate(100L, CostItemType.FINISHED, 9L))
                .thenAnswer(inv -> Optional.ofNullable(stored.get()));
        when(balanceRepository.saveAndFlush(any(CostItemBalance.class))).thenAnswer(inv -> {
            CostItemBalance b = inv.getArgument(0);
            setId(b, 55L);
            stored.set(b);
            return b;
        });
        when(balanceRepository.save(any(CostItemBalance.class))).thenAnswer(inv -> inv.getArgument(0));

        service.recordInbound(
                CostItemType.FINISHED, 9L, new BigDecimal("6"), new BigDecimal("100"), "receipt", 1L);

        verify(runningWacService)
                .applyInbound(CostItemType.FINISHED, 9L, new BigDecimal("6"), new BigDecimal("100"));
        ArgumentCaptor<CostItemBalance> cap = ArgumentCaptor.forClass(CostItemBalance.class);
        verify(balanceRepository).save(cap.capture());
        assertThat(cap.getValue().getInboundQty()).isEqualByComparingTo("6");
        assertThat(cap.getValue().getInboundValue()).isEqualByComparingTo("600");
        ArgumentCaptor<CostMovement> mov = ArgumentCaptor.forClass(CostMovement.class);
        verify(movementRepository).save(mov.capture());
        assertThat(mov.getValue().getPeriodId()).isEqualTo(100L);
    }

    private static void setId(Object entity, Long id) {
        try {
            var field = entity.getClass().getDeclaredField("id");
            field.setAccessible(true);
            field.set(entity, id);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
