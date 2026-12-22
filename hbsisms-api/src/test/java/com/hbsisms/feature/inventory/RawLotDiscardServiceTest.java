package com.hbsisms.feature.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.hbsisms.common.exception.ApiException;
import com.hbsisms.feature.approval.ApprovalStatus;
import com.hbsisms.feature.approval.ApprovalTask;
import com.hbsisms.feature.approval.ApprovalTaskRepository;
import com.hbsisms.feature.approval.ApprovalType;
import com.hbsisms.feature.inventory.dto.RawLotDiscardRequest;
import com.hbsisms.feature.inventory.dto.RawLotDiscardResponse;
import com.hbsisms.feature.system.AuditLogService;
import com.hbsisms.feature.system.OwnerNotifier;
import com.hbsisms.feature.user.AppUser;
import com.hbsisms.feature.user.UserRepository;
import com.hbsisms.security.AuthUser;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

@ExtendWith(MockitoExtension.class)
class RawLotDiscardServiceTest {

    /** 23/11/2026 10:00 giờ VN. */
    private static final Instant NOW = Instant.parse("2026-11-23T03:00:00Z");
    private static final AuthUser OWNER = new AuthUser(1L, "owner", "owner", Set.of("inventory", "approve"));
    private static final AuthUser WAREHOUSE = new AuthUser(3L, "kho", "warehouse", Set.of("inventory"));

    @Mock
    private RawMaterialStockService rawMaterialStockService;
    @Mock
    private RawMaterialLotRepository lotRepository;
    @Mock
    private RawLotDiscardApprovalRepository requestRepository;
    @Mock
    private ApprovalTaskRepository approvalTaskRepository;
    @Mock
    private UserRepository userRepository;
    @Mock
    private AuditLogService auditLogService;
    @Mock
    private OwnerNotifier ownerNotifier;

    private RawLotDiscardService service;
    private RawMaterialLot inDate;
    private RawMaterialLot expired;

    @BeforeEach
    void setUp() {
        service = new RawLotDiscardService(
                rawMaterialStockService,
                lotRepository,
                requestRepository,
                approvalTaskRepository,
                userRepository,
                auditLogService,
                ownerNotifier,
                Clock.fixed(NOW, ZoneOffset.UTC));
        RawMaterial fish = new RawMaterial();
        setId(fish, 3L);
        fish.setName("Cá đao");
        fish.setUnit("kg");
        inDate = lot(11L, fish, "NVL-261211-01", "9", LocalDate.of(2027, 1, 11));
        expired = lot(12L, fish, "NVL-261107-01", "10", LocalDate.of(2026, 11, 21));
    }

    @Test
    void owner_discardsImmediately_withoutApprovalTask() {
        when(lotRepository.findById(11L)).thenReturn(Optional.of(inDate));
        when(rawMaterialStockService.discard(eq(11L), eq("DAMAGED"), any(), any(), any())).thenReturn(inDate);

        RawLotDiscardResponse result =
                service.submit(11L, new RawLotDiscardRequest("damaged", null, new BigDecimal("4")), OWNER);

        assertThat(result.pendingApproval()).isFalse();
        verify(rawMaterialStockService).discard(eq(11L), eq("DAMAGED"), any(), eq(new BigDecimal("4")), any());
        verify(approvalTaskRepository, never()).save(any());
        verify(requestRepository, never()).saveAndFlush(any());
    }

    @Test
    void warehouse_inDateLot_createsPendingRequest_andApprovalTask() {
        when(lotRepository.findById(11L)).thenReturn(Optional.of(inDate));
        when(requestRepository.saveAndFlush(any())).thenAnswer(inv -> {
            RawLotDiscardApproval r = inv.getArgument(0);
            setId(r, 50L);
            return r;
        });

        RawLotDiscardResponse result =
                service.submit(11L, new RawLotDiscardRequest("damaged", "Rã đông", new BigDecimal("4")), WAREHOUSE);

        assertThat(result.pendingApproval()).isTrue();
        assertThat(result.requestId()).isEqualTo(50L);
        verify(rawMaterialStockService, never()).discard(anyLong(), any(), any(), any(), any());
        ArgumentCaptor<RawLotDiscardApproval> saved = ArgumentCaptor.forClass(RawLotDiscardApproval.class);
        verify(requestRepository).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getQty()).isEqualByComparingTo("4");
        assertThat(saved.getValue().getReason()).isEqualTo("damaged");
        ArgumentCaptor<ApprovalTask> task = ArgumentCaptor.forClass(ApprovalTask.class);
        verify(approvalTaskRepository).save(task.capture());
        assertThat(task.getValue().getApprovalType()).isEqualTo(ApprovalType.RAW_LOT_DISCARD);
        assertThat(task.getValue().getRefType()).isEqualTo(RawLotDiscardService.REF_TYPE);
        assertThat(task.getValue().getTitle()).contains("NVL-261211-01").contains("−4 kg").contains("Hư hỏng");
        verify(ownerNotifier).notifyOwners(eq("approval"), any(), any(), eq("/approvals"));
    }

    @Test
    void warehouse_expiredLot_requestsWholeRemaining() {
        when(lotRepository.findById(12L)).thenReturn(Optional.of(expired));
        when(requestRepository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

        service.submit(12L, new RawLotDiscardRequest("expired", null, null), WAREHOUSE);

        ArgumentCaptor<RawLotDiscardApproval> saved = ArgumentCaptor.forClass(RawLotDiscardApproval.class);
        verify(requestRepository).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getQty()).isEqualByComparingTo("10");
    }

    @Test
    void inDateLot_withoutQty_isRejected() {
        when(lotRepository.findById(11L)).thenReturn(Optional.of(inDate));

        assertThatThrownBy(() -> service.submit(11L, new RawLotDiscardRequest("damaged", null, null), WAREHOUSE))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("số lượng");
    }

    @Test
    void secondPendingRequestOnSameLot_isRejected() {
        when(lotRepository.findById(11L)).thenReturn(Optional.of(inDate));
        when(requestRepository.existsByLot_IdAndStatus(11L, ApprovalStatus.PENDING)).thenReturn(true);

        assertThatThrownBy(() -> service.submit(11L, new RawLotDiscardRequest("damaged", null, BigDecimal.ONE), WAREHOUSE))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus()).isEqualTo(HttpStatus.CONFLICT));
        verify(requestRepository, never()).saveAndFlush(any());
    }

    @Test
    void approve_discardsRequestedQty() {
        RawLotDiscardApproval pending = pending(60L, inDate, "4", "damaged");
        when(requestRepository.findDetailedById(60L)).thenReturn(Optional.of(pending));
        AppUser owner = new AppUser();

        service.applyDecision(60L, true, owner, "ok");

        assertThat(pending.getStatus()).isEqualTo(ApprovalStatus.APPROVED);
        verify(rawMaterialStockService).discard(eq(11L), eq("damaged"), any(), eq(new BigDecimal("4")), eq(owner));
    }

    @Test
    void reject_leavesStockUntouched() {
        RawLotDiscardApproval pending = pending(61L, inDate, "4", "damaged");
        when(requestRepository.findDetailedById(61L)).thenReturn(Optional.of(pending));

        service.applyDecision(61L, false, new AppUser(), "không bỏ");

        assertThat(pending.getStatus()).isEqualTo(ApprovalStatus.REJECTED);
        verify(rawMaterialStockService, never()).discard(anyLong(), any(), any(), any(), any());
    }

    @Test
    void decidingTwice_isRejected() {
        RawLotDiscardApproval done = pending(62L, inDate, "4", "damaged");
        done.setStatus(ApprovalStatus.APPROVED);
        when(requestRepository.findDetailedById(62L)).thenReturn(Optional.of(done));

        assertThatThrownBy(() -> service.applyDecision(62L, true, new AppUser(), null))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus()).isEqualTo(HttpStatus.CONFLICT));
    }

    private static RawLotDiscardApproval pending(Long id, RawMaterialLot lot, String qty, String reason) {
        RawLotDiscardApproval r = new RawLotDiscardApproval();
        setId(r, id);
        r.setLot(lot);
        r.setQty(new BigDecimal(qty));
        r.setReason(reason);
        r.setStatus(ApprovalStatus.PENDING);
        return r;
    }

    private static RawMaterialLot lot(Long id, RawMaterial material, String code, String remaining, LocalDate exp) {
        RawMaterialLot lot = new RawMaterialLot();
        setId(lot, id);
        lot.setRawMaterial(material);
        lot.setLotCode(code);
        lot.setQtyReceived(new BigDecimal(remaining));
        lot.setQtyRemaining(new BigDecimal(remaining));
        lot.setExpDate(exp);
        return lot;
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
