package com.hbsisms.feature.costing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.hbsisms.common.exception.ApiException;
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
    void inbound_withoutOpenPeriod_throwsConflict() {
        when(periodRepository.findByStatus(CostPeriodStatus.OPEN)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.recordInbound(
                        CostItemType.FINISHED, 9L, new BigDecimal("6"), new BigDecimal("62823.04"), "receipt", 1L))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("Chưa có kỳ giá vốn đang mở");

        verify(runningWacService, never()).applyInbound(any(), any(), any(), any());
        verify(movementRepository, never()).save(any());
    }

    @Test
    void outbound_withoutOpenPeriod_throwsConflict() {
        when(periodRepository.findByStatus(CostPeriodStatus.OPEN)).thenReturn(Optional.empty());

        assertThatThrownBy(
                        () -> service.recordOutbound(CostItemType.RAW_MATERIAL, 3L, new BigDecimal("2"), "issue", 7L))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("Chưa có kỳ giá vốn đang mở");

        verify(runningWacService, never()).applyOutbound(any(), any(), any());
        verify(movementRepository, never()).save(any());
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
