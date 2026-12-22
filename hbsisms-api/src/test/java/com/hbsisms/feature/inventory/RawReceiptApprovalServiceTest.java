package com.hbsisms.feature.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.hbsisms.common.exception.ApiException;
import com.hbsisms.feature.approval.ApprovalStatus;
import com.hbsisms.feature.approval.ApprovalTask;
import com.hbsisms.feature.approval.ApprovalTaskRepository;
import com.hbsisms.feature.approval.ApprovalType;
import com.hbsisms.feature.inventory.dto.RawReceiptCompleteLineRequest;
import com.hbsisms.feature.inventory.dto.RawReceiptCompleteRequest;
import com.hbsisms.feature.system.AuditLogService;
import com.hbsisms.feature.system.NotificationService;
import com.hbsisms.feature.system.OwnerNotifier;
import com.hbsisms.feature.user.AppUser;
import com.hbsisms.feature.user.UserRepository;
import com.hbsisms.security.AuthUser;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class RawReceiptApprovalServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-23T03:00:00Z");
    private static final AuthUser OWNER = new AuthUser(1L, "owner", "owner", Set.of("inventory", "approve"));
    private static final AuthUser WAREHOUSE = new AuthUser(3L, "kho", "warehouse", Set.of("inventory"));

    @Mock
    private GoodsReceiptService goodsReceiptService;
    @Mock
    private GoodsReceiptRepository goodsReceiptRepository;
    @Mock
    private GoodsReceiptLineRepository goodsReceiptLineRepository;
    @Mock
    private RawReceiptCompletionApprovalRepository requestRepository;
    @Mock
    private ApprovalTaskRepository approvalTaskRepository;
    @Mock
    private UserRepository userRepository;
    @Mock
    private AuditLogService auditLogService;
    @Mock
    private OwnerNotifier ownerNotifier;
    @Mock
    private NotificationService notificationService;

    private final ObjectMapper objectMapper = JsonMapper.builder().findAndAddModules().build();
    private RawReceiptApprovalService service;
    private GoodsReceipt receipt;
    private GoodsReceiptLine line;
    private RawReceiptCompleteRequest request;

    @BeforeEach
    void setUp() {
        service = new RawReceiptApprovalService(
                goodsReceiptService,
                goodsReceiptRepository,
                goodsReceiptLineRepository,
                requestRepository,
                approvalTaskRepository,
                userRepository,
                auditLogService,
                ownerNotifier,
                notificationService,
                objectMapper,
                new RawReceiptProperties(false, false),
                Clock.fixed(NOW, ZoneOffset.UTC));
        receipt = new GoodsReceipt();
        setId(receipt, 7L);
        receipt.setCode("PN-0306");
        RawMaterial fish = new RawMaterial();
        setId(fish, 3L);
        fish.setName("Cá đao");
        fish.setUnit("kg");
        line = new GoodsReceiptLine();
        setId(line, 70L);
        line.setReceipt(receipt);
        line.setRawMaterial(fish);
        line.setQtyExpected(new BigDecimal("10"));
        line.setQtyTolerancePercent(new BigDecimal("2"));
        request = new RawReceiptCompleteRequest(
                List.of(new RawReceiptCompleteLineRequest(
                        70L, new BigDecimal("10"), null, LocalDate.of(2026, 11, 20), LocalDate.of(2027, 2, 20),
                        new BigDecimal("150000"), null)),
                null,
                LocalDate.of(2026, 11, 23));
    }

    @Test
    void owner_completesImmediately_withoutApprovalTask() {
        service.submit(7L, request, OWNER);

        verify(goodsReceiptService).complete(7L, request, 1L);
        verify(goodsReceiptService, never()).validateForApproval(anyLong(), any());
        verify(approvalTaskRepository, never()).save(any());
    }

    @Test
    void warehouse_createsPendingRequest_doesNotTouchStock() {
        when(goodsReceiptService.validateForApproval(7L, request)).thenReturn(request);
        when(goodsReceiptRepository.findById(7L)).thenReturn(Optional.of(receipt));
        when(goodsReceiptLineRepository.findByReceipt_IdOrderByLineNoAsc(7L)).thenReturn(List.of(line));
        when(requestRepository.saveAndFlush(any())).thenAnswer(inv -> {
            RawReceiptCompletionApproval r = inv.getArgument(0);
            setId(r, 90L);
            return r;
        });

        service.submit(7L, request, WAREHOUSE);

        verify(goodsReceiptService, never()).complete(anyLong(), any(), any());
        verify(goodsReceiptService).markCompletionPending(7L, true);
        ArgumentCaptor<RawReceiptCompletionApproval> saved = ArgumentCaptor.forClass(RawReceiptCompletionApproval.class);
        verify(requestRepository).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getStatus()).isEqualTo(ApprovalStatus.PENDING);
        assertThat(saved.getValue().getTotalAmount()).isEqualByComparingTo("1500000");

        ArgumentCaptor<ApprovalTask> task = ArgumentCaptor.forClass(ApprovalTask.class);
        verify(approvalTaskRepository).save(task.capture());
        assertThat(task.getValue().getApprovalType()).isEqualTo(ApprovalType.RAW_RECEIPT);
        assertThat(task.getValue().getRefType()).isEqualTo(RawReceiptApprovalService.REF_TYPE);
        assertThat(task.getValue().getRefId()).isEqualTo(90L);
        assertThat(task.getValue().getTitle()).isEqualTo("Nhập kho PN-0306: Cá đao 10 kg — 1.500.000đ");
        verify(ownerNotifier).notifyOwners(eq("approval"), any(), any(), eq("/approvals"));
        verify(auditLogService).record(eq(3L), eq("request_complete"), eq("goods_receipt"), eq(7L), any());
    }

    @Test
    void title_showsShortBeyondTolerance() {
        assertThat(titleFor("7")).isEqualTo(
                "Nhập kho PN-0306: Cá đao 7 kg (đặt 10, thiếu 3, vượt mức cho phép) — 1.050.000đ");
    }

    @Test
    void title_showsExcessBeyondTolerance() {
        assertThat(titleFor("13")).contains("Cá đao 13 kg (đặt 10, dư 3, vượt mức cho phép)");
    }

    @Test
    void title_withinTolerance_showsDiffWithoutOverLimitFlag() {
        assertThat(titleFor("9.9")).contains("Cá đao 9.9 kg (đặt 10, thiếu 0.1)").doesNotContain("vượt mức");
    }

    @Test
    void title_exactQuantity_hasNoVarianceText() {
        assertThat(titleFor("10")).contains("Cá đao 10 kg —").doesNotContain("đặt");
    }

    /** Nhân viên kho khai {@code qty} thực nhận → tiêu đề việc duyệt Chủ thấy. */
    private String titleFor(String qty) {
        RawReceiptCompleteRequest declared = new RawReceiptCompleteRequest(
                List.of(new RawReceiptCompleteLineRequest(
                        70L, new BigDecimal(qty), null, LocalDate.of(2026, 11, 20), LocalDate.of(2027, 2, 20),
                        new BigDecimal("150000"), null)),
                null,
                LocalDate.of(2026, 11, 23));
        when(goodsReceiptService.validateForApproval(7L, declared)).thenReturn(declared);
        when(goodsReceiptRepository.findById(7L)).thenReturn(Optional.of(receipt));
        when(goodsReceiptLineRepository.findByReceipt_IdOrderByLineNoAsc(7L)).thenReturn(List.of(line));
        when(requestRepository.saveAndFlush(any())).thenAnswer(inv -> {
            RawReceiptCompletionApproval r = inv.getArgument(0);
            setId(r, 90L);
            return r;
        });

        service.submit(7L, declared, WAREHOUSE);

        ArgumentCaptor<ApprovalTask> task = ArgumentCaptor.forClass(ApprovalTask.class);
        verify(approvalTaskRepository).save(task.capture());
        return task.getValue().getTitle();
    }

    @Test
    void approve_completesWithStoredPayload_asRequester() throws Exception {
        AppUser staff = new AppUser();
        setId(staff, 3L);
        RawReceiptCompletionApproval pending = pending(staff);
        when(requestRepository.findDetailedById(90L)).thenReturn(Optional.of(pending));
        AppUser owner = new AppUser();
        setId(owner, 1L);

        service.applyDecision(90L, true, owner, "OK");

        ArgumentCaptor<RawReceiptCompleteRequest> payload = ArgumentCaptor.forClass(RawReceiptCompleteRequest.class);
        verify(goodsReceiptService).completeApproved(eq(7L), payload.capture(), eq(3L));
        assertThat(payload.getValue()).isEqualTo(request);
        assertThat(pending.getStatus()).isEqualTo(ApprovalStatus.APPROVED);
        verify(goodsReceiptService, never()).markCompletionPending(anyLong(), eq(false));
    }

    @Test
    void reject_clearsPendingFlag_withoutStock() throws Exception {
        RawReceiptCompletionApproval pending = pending(null);
        when(requestRepository.findDetailedById(90L)).thenReturn(Optional.of(pending));

        service.applyDecision(90L, false, null, "Sai đơn giá");

        verify(goodsReceiptService, never()).completeApproved(anyLong(), any(), any());
        verify(goodsReceiptService).markCompletionPending(7L, false);
        assertThat(pending.getStatus()).isEqualTo(ApprovalStatus.REJECTED);
        assertThat(pending.getReviewNote()).isEqualTo("Sai đơn giá");
    }

    @Test
    void decide_twice_rejected() throws Exception {
        RawReceiptCompletionApproval done = pending(null);
        done.setStatus(ApprovalStatus.APPROVED);
        when(requestRepository.findDetailedById(90L)).thenReturn(Optional.of(done));

        assertThatThrownBy(() -> service.applyDecision(90L, true, null, null)).isInstanceOf(ApiException.class);
        verify(goodsReceiptService, never()).completeApproved(anyLong(), any(), any());
    }

    private RawReceiptCompletionApproval pending(AppUser requester) throws Exception {
        RawReceiptCompletionApproval pending = new RawReceiptCompletionApproval();
        setId(pending, 90L);
        pending.setReceipt(receipt);
        pending.setPayload(objectMapper.writeValueAsString(request));
        pending.setRequestedBy(requester);
        return pending;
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
