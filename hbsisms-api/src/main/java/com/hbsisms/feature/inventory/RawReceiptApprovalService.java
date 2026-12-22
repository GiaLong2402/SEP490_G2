package com.hbsisms.feature.inventory;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hbsisms.common.exception.ApiException;
import com.hbsisms.common.text.Strings;
import com.hbsisms.feature.approval.ApprovalStatus;
import com.hbsisms.feature.approval.ApprovalTask;
import com.hbsisms.feature.approval.ApprovalTaskRepository;
import com.hbsisms.feature.approval.ApprovalType;
import com.hbsisms.feature.inventory.dto.GoodsReceiptResponse;
import com.hbsisms.feature.inventory.dto.RawReceiptCompleteLineRequest;
import com.hbsisms.feature.inventory.dto.RawReceiptCompleteRequest;
import com.hbsisms.feature.inventory.dto.RawReceiptCompletionRequestResponse;
import com.hbsisms.feature.inventory.dto.RawReceiptReviewRequest;
import com.hbsisms.feature.inventory.dto.ReceiptExcessRequest;
import com.hbsisms.feature.inventory.dto.ReceiptVarianceNoteRequest;
import com.hbsisms.feature.system.AuditLogService;
import com.hbsisms.feature.system.NotificationService;
import com.hbsisms.feature.system.OwnerNotifier;
import com.hbsisms.feature.user.AppUser;
import com.hbsisms.feature.user.UserRepository;
import com.hbsisms.security.AuthUser;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Nhập kho phiếu nguyên liệu. Chủ / Quản trị nhập ngay; nhân viên kho khai số thực nhận, lô, đơn giá rồi gửi duyệt —
 * tồn chỉ cộng khi Chủ duyệt, nhập đúng dữ liệu đã khai.
 */
@Service
@Transactional(readOnly = true)
public class RawReceiptApprovalService {

    public static final String REF_TYPE = "raw_receipt_completion";
    static final String APPROVE_PERMISSION = "approve";
    static final String TYPE_REJECTED = "raw-receipt-completion-rejected";
    static final String EXCESS_RECEIVE = "receive";
    static final String EXCESS_REJECT = "reject";
    static final String SHORT_ACCEPT = "accept";
    static final String SHORT_COMPENSATE = "compensate";

    private final GoodsReceiptService goodsReceiptService;
    private final GoodsReceiptRepository goodsReceiptRepository;
    private final GoodsReceiptLineRepository goodsReceiptLineRepository;
    private final RawReceiptCompletionApprovalRepository requestRepository;
    private final ApprovalTaskRepository approvalTaskRepository;
    private final UserRepository userRepository;
    private final AuditLogService auditLogService;
    private final OwnerNotifier ownerNotifier;
    private final NotificationService notificationService;
    private final ObjectMapper objectMapper;
    private final RawReceiptProperties rawReceiptProperties;
    private final Clock clock;

    public RawReceiptApprovalService(
            GoodsReceiptService goodsReceiptService,
            GoodsReceiptRepository goodsReceiptRepository,
            GoodsReceiptLineRepository goodsReceiptLineRepository,
            RawReceiptCompletionApprovalRepository requestRepository,
            ApprovalTaskRepository approvalTaskRepository,
            UserRepository userRepository,
            AuditLogService auditLogService,
            OwnerNotifier ownerNotifier,
            NotificationService notificationService,
            ObjectMapper objectMapper,
            RawReceiptProperties rawReceiptProperties,
            Clock clock) {
        this.notificationService = notificationService;
        this.rawReceiptProperties = rawReceiptProperties;
        this.goodsReceiptService = goodsReceiptService;
        this.goodsReceiptRepository = goodsReceiptRepository;
        this.goodsReceiptLineRepository = goodsReceiptLineRepository;
        this.requestRepository = requestRepository;
        this.approvalTaskRepository = approvalTaskRepository;
        this.userRepository = userRepository;
        this.auditLogService = auditLogService;
        this.ownerNotifier = ownerNotifier;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    /** @return phiếu sau khi nhập kho (Chủ) hoặc phiếu đang chờ duyệt ({@code completionPending = true}). */
    @Transactional
    public GoodsReceiptResponse submit(Long receiptId, RawReceiptCompleteRequest request, AuthUser actor) {
        Long actorId = actor == null ? null : actor.id();
        if (canApprove(actor)) {
            return goodsReceiptService.complete(receiptId, request, actorId);
        }

        RawReceiptCompleteRequest checked = goodsReceiptService.validateForApproval(receiptId, request);
        GoodsReceipt receipt = goodsReceiptRepository
                .findById(receiptId)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy phiếu nhập"));
        List<GoodsReceiptLine> lines = goodsReceiptLineRepository.findByReceipt_IdOrderByLineNoAsc(receiptId);
        AppUser requester = actorId == null ? null : userRepository.findById(actorId).orElse(null);

        RawReceiptCompletionApproval pending = new RawReceiptCompletionApproval();
        pending.setReceipt(receipt);
        pending.setPayload(write(checked));
        pending.setTotalAmount(totalOf(checked));
        pending.setStatus(ApprovalStatus.PENDING);
        pending.setRequestedBy(requester);
        RawReceiptCompletionApproval saved = requestRepository.saveAndFlush(pending);

        goodsReceiptService.markCompletionPending(receiptId, true);
        String summary = openApprovalTask(saved, receipt, lines, checked, requester);

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("code", receipt.getCode());
        detail.put("totalAmount", saved.getTotalAmount());
        // Hiện ở lịch sử phiếu: các món đã khai (kèm dư / thiếu) và ghi chú của kho.
        detail.put("items", summary);
        String staffNote = Strings.trimToNull(checked.note());
        if (staffNote != null) {
            detail.put("note", staffNote);
        }
        auditLogService.record(
                actorId, GoodsReceiptService.AUDIT_REQUEST_COMPLETE, GoodsReceiptService.REF_TYPE, receiptId, detail);
        return goodsReceiptService.get(receiptId);
    }

    /** Gọi từ {@link com.hbsisms.feature.approval.ApprovalService} khi Chủ quyết định. Chỉ cộng tồn khi duyệt. */
    @Transactional
    public void applyDecision(Long requestId, boolean approved, AppUser actor, String reviewNote) {
        RawReceiptCompletionApproval pending = requestRepository
                .findDetailedById(requestId)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy yêu cầu nhập kho"));
        if (pending.getStatus() != ApprovalStatus.PENDING) {
            throw ApiException.conflict("Yêu cầu nhập kho không còn ở trạng thái chờ duyệt");
        }
        pending.setStatus(approved ? ApprovalStatus.APPROVED : ApprovalStatus.REJECTED);
        pending.setReviewedBy(actor);
        pending.setReviewedAt(Instant.now(clock));
        pending.setReviewNote(Strings.trimToNull(reviewNote));
        requestRepository.save(pending);

        Long receiptId = pending.getReceipt().getId();
        Long actorId = actor == null ? null : actor.getId();
        if (approved) {
            Long requesterId = pending.getRequestedBy() == null ? actorId : pending.getRequestedBy().getId();
            goodsReceiptService.completeApproved(receiptId, read(pending.getPayload()), requesterId);
        } else {
            goodsReceiptService.markCompletionPending(receiptId, false);
            notifyRejected(pending);
        }
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("code", pending.getReceipt().getCode());
        if (pending.getReviewNote() != null) {
            detail.put("note", pending.getReviewNote());
        }
        auditLogService.record(
                actorId,
                approved ? GoodsReceiptService.AUDIT_APPROVE_COMPLETE : GoodsReceiptService.AUDIT_REJECT_COMPLETE,
                GoodsReceiptService.REF_TYPE,
                receiptId,
                detail);
    }

    /** Báo nhân viên đã khai là Chủ từ chối, kèm lý do để khai lại cho đúng. */
    private void notifyRejected(RawReceiptCompletionApproval pending) {
        String reason = pending.getReviewNote() == null ? "" : ". Lý do: " + pending.getReviewNote();
        notificationService.notifyUser(
                pending.getRequestedBy(),
                TYPE_REJECTED,
                "Chủ cửa hàng từ chối nhập kho " + pending.getReceipt().getCode(),
                "Phiếu quay về Chờ nhập, vui lòng khai lại" + reason,
                "/receipts/" + pending.getReceipt().getId());
    }

    /** Dữ liệu nhân viên kho đã khai của phiếu đang chờ duyệt nhập kho. */
    public RawReceiptCompletionRequestResponse pendingRequest(Long receiptId) {
        RawReceiptCompletionApproval pending = requestRepository
                .findPendingByReceiptId(receiptId)
                .orElseThrow(() -> ApiException.notFound("Phiếu không có yêu cầu nhập kho đang chờ duyệt"));
        AppUser requester = pending.getRequestedBy();
        return new RawReceiptCompletionRequestResponse(
                pending.getId(),
                requester == null ? null : requester.getFullName(),
                pending.getRequestedAt(),
                pending.getTotalAmount(),
                read(pending.getPayload()));
    }

    /**
     * Chủ duyệt nhập kho ngay trên phiếu: duyệt thì nhập kho rồi xử lý luôn phần dư / thiếu vượt mức theo lựa chọn,
     * tất cả trong một giao dịch (lỗi ở đâu thì không cộng gì).
     */
    @Transactional
    public GoodsReceiptResponse review(Long receiptId, RawReceiptReviewRequest body, AuthUser actor) {
        if (!canApprove(actor)) {
            throw ApiException.forbidden("Chỉ Chủ cửa hàng được duyệt nhập kho");
        }
        RawReceiptCompletionApproval pending = requestRepository
                .findPendingByReceiptId(receiptId)
                .orElseThrow(() -> ApiException.conflict("Phiếu không có yêu cầu nhập kho đang chờ duyệt"));
        AppUser approver = userRepository
                .findById(actor.id())
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy người dùng"));
        String note = Strings.trimToNull(body.note());

        applyDecision(pending.getId(), body.approved(), approver, note);
        if (body.approved()) {
            settleVariance(receiptId, body, actor.id(), note);
        }

        approvalTaskRepository
                .findByRefTypeAndRefIdAndStatus(REF_TYPE, pending.getId(), ApprovalStatus.PENDING)
                .ifPresent(task -> {
                    task.setStatus(body.approved() ? ApprovalStatus.APPROVED : ApprovalStatus.REJECTED);
                    task.setDecidedBy(approver);
                    task.setDecidedAt(Instant.now(clock));
                    task.setNote(note);
                    approvalTaskRepository.save(task);
                });
        return goodsReceiptService.get(receiptId);
    }

    private void settleVariance(Long receiptId, RawReceiptReviewRequest body, Long actorId, String note) {
        List<GoodsReceiptLine> lines = goodsReceiptLineRepository.findByReceipt_IdOrderByLineNoAsc(receiptId);
        List<GoodsReceiptLine> excess = lines.stream().filter(GoodsReceiptLine::hasPendingExcess).toList();
        if (!excess.isEmpty()) {
            if (EXCESS_RECEIVE.equals(body.excessAction())) {
                // Phần dư cùng lô hàng nhân viên đã khai: dùng NSX / HSD / đơn giá của dòng.
                List<ReceiptExcessRequest.Line> receive = excess.stream()
                        .map(line -> new ReceiptExcessRequest.Line(
                                line.getId(), line.getQtyExcessPending(), null, line.getMfgDate(), line.getExpDate()))
                        .toList();
                goodsReceiptService.receiveExcess(receiptId, new ReceiptExcessRequest(receive, note), actorId);
            } else if (EXCESS_REJECT.equals(body.excessAction())) {
                goodsReceiptService.rejectExcess(receiptId, new ReceiptVarianceNoteRequest(note), actorId);
            } else {
                throw ApiException.badRequest("Vui lòng chọn nhận hay không lấy phần giao dư");
            }
        }
        boolean shortPending = goodsReceiptRepository
                .findById(receiptId)
                .map(r -> Boolean.TRUE.equals(r.getShortPending()))
                .orElse(false);
        if (shortPending) {
            if (SHORT_ACCEPT.equals(body.shortAction())) {
                goodsReceiptService.acceptShort(receiptId, new ReceiptVarianceNoteRequest(note), actorId);
            } else if (!SHORT_COMPENSATE.equals(body.shortAction())) {
                throw ApiException.badRequest("Vui lòng chọn chấp nhận thiếu hay lập phiếu bù");
            }
        }
    }

    public Long receiptIdOf(Long requestId) {
        return requestRepository
                .findDetailedById(requestId)
                .map(r -> r.getReceipt().getId())
                .orElse(null);
    }

    static boolean canApprove(AuthUser actor) {
        return actor != null && actor.permissions() != null && actor.permissions().contains(APPROVE_PERMISSION);
    }

    static BigDecimal totalOf(RawReceiptCompleteRequest request) {
        BigDecimal total = BigDecimal.ZERO;
        for (RawReceiptCompleteLineRequest line : request.lines()) {
            if (line.qtyReceived() != null && line.qtyReceived().signum() > 0 && line.unitPrice() != null) {
                total = total.add(line.qtyReceived().multiply(line.unitPrice()));
            }
        }
        return total.setScale(2, RoundingMode.HALF_UP);
    }

    /** @return tóm tắt các món đã khai (kèm dư / thiếu) và tổng tiền, cũng là tiêu đề việc duyệt */
    private String openApprovalTask(
            RawReceiptCompletionApproval pending,
            GoodsReceipt receipt,
            List<GoodsReceiptLine> lines,
            RawReceiptCompleteRequest request,
            AppUser requester) {
        Map<Long, GoodsReceiptLine> byId =
                lines.stream().collect(Collectors.toMap(GoodsReceiptLine::getId, Function.identity()));
        List<String> items = new ArrayList<>();
        for (RawReceiptCompleteLineRequest input : request.lines()) {
            GoodsReceiptLine line = byId.get(input.lineId());
            if (line == null || input.qtyReceived() == null) {
                continue;
            }
            RawMaterial material = line.getRawMaterial();
            String unit = material.getUnit() == null ? "" : " " + material.getUnit();
            items.add(material.getName() + " " + plain(input.qtyReceived()) + unit + varianceText(line, input.qtyReceived()));
        }
        String summary = String.join(", ", items) + " — " + formatVnd(pending.getTotalAmount());
        String title = "Nhập kho " + receipt.getCode() + ": " + summary;

        ApprovalTask task = new ApprovalTask();
        task.setApprovalType(ApprovalType.RAW_RECEIPT);
        task.setRefType(REF_TYPE);
        task.setRefId(pending.getId());
        task.setTitle(title.length() > 200 ? title.substring(0, 199) + "…" : title);
        task.setStatus(ApprovalStatus.PENDING);
        task.setRequestedBy(requester);
        approvalTaskRepository.save(task);
        ownerNotifier.notifyOwners("approval", "Có việc chờ duyệt", task.getTitle(), "/approvals");
        return summary;
    }

    /**
     * Phần lệch so với số đặt để Chủ nắm khi duyệt, ví dụ " (đặt 12, thiếu 2, vượt mức cho phép)". Giao đúng số đặt
     * thì không ghi gì; lệch trong mức cho phép thì ghi số lệch nhưng không báo vượt mức.
     */
    private String varianceText(GoodsReceiptLine line, BigDecimal received) {
        BigDecimal expected = line.getQtyExpected();
        if (expected == null || expected.signum() <= 0) {
            return "";
        }
        BigDecimal diff = received.subtract(expected);
        if (diff.signum() == 0) {
            return "";
        }
        String text = " (đặt " + plain(expected) + ", " + (diff.signum() < 0 ? "thiếu " : "dư ") + plain(diff.abs());
        if (rawReceiptProperties.exceeded(line, received) != 0) {
            text += ", vượt mức cho phép";
        }
        return text + ")";
    }

    private static String plain(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }

    private String write(RawReceiptCompleteRequest request) {
        try {
            return objectMapper.writeValueAsString(request);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Không lưu được dữ liệu nhập kho", ex);
        }
    }

    private RawReceiptCompleteRequest read(String payload) {
        try {
            return objectMapper.readValue(payload, RawReceiptCompleteRequest.class);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Không đọc được dữ liệu nhập kho đã khai", ex);
        }
    }

    private static String formatVnd(BigDecimal amount) {
        long value = amount == null ? 0 : amount.setScale(0, RoundingMode.HALF_UP).longValue();
        return String.format(Locale.ROOT, "%,d", value).replace(',', '.') + "đ";
    }
}
