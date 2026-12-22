package com.hbsisms.feature.inventory;

import com.hbsisms.common.exception.ApiException;
import com.hbsisms.common.text.Strings;
import com.hbsisms.feature.approval.ApprovalStatus;
import com.hbsisms.feature.approval.ApprovalTask;
import com.hbsisms.feature.approval.ApprovalTaskRepository;
import com.hbsisms.feature.approval.ApprovalType;
import com.hbsisms.feature.inventory.dto.RawLotDiscardRequest;
import com.hbsisms.feature.inventory.dto.RawLotDiscardResponse;
import com.hbsisms.feature.inventory.dto.RawMaterialLotResponse;
import com.hbsisms.feature.system.AuditLogService;
import com.hbsisms.feature.system.OwnerNotifier;
import com.hbsisms.feature.user.AppUser;
import com.hbsisms.feature.user.UserRepository;
import com.hbsisms.security.AuthUser;
import java.math.BigDecimal;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Bỏ lô nguyên liệu (hết hạn / hư hỏng / khác). Chủ / Quản trị bỏ ngay; nhân viên kho gửi yêu cầu,
 * tồn chỉ bị trừ khi Chủ duyệt. Lô còn hạn bỏ theo số lượng nhập; lô hết hạn bỏ toàn bộ phần còn.
 */
@Service
@Transactional(readOnly = true)
public class RawLotDiscardService {

    public static final String REF_TYPE = "raw_lot_discard_request";
    static final String APPROVE_PERMISSION = "approve";
    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");

    private final RawMaterialStockService rawMaterialStockService;
    private final RawMaterialLotRepository lotRepository;
    private final RawLotDiscardApprovalRepository requestRepository;
    private final ApprovalTaskRepository approvalTaskRepository;
    private final UserRepository userRepository;
    private final AuditLogService auditLogService;
    private final OwnerNotifier ownerNotifier;
    private final Clock clock;

    public RawLotDiscardService(
            RawMaterialStockService rawMaterialStockService,
            RawMaterialLotRepository lotRepository,
            RawLotDiscardApprovalRepository requestRepository,
            ApprovalTaskRepository approvalTaskRepository,
            UserRepository userRepository,
            AuditLogService auditLogService,
            OwnerNotifier ownerNotifier,
            Clock clock) {
        this.rawMaterialStockService = rawMaterialStockService;
        this.lotRepository = lotRepository;
        this.requestRepository = requestRepository;
        this.approvalTaskRepository = approvalTaskRepository;
        this.userRepository = userRepository;
        this.auditLogService = auditLogService;
        this.ownerNotifier = ownerNotifier;
        this.clock = clock;
    }

    @Transactional
    public RawLotDiscardResponse submit(Long lotId, RawLotDiscardRequest request, AuthUser actor) {
        String reasonCode = request == null ? null : request.reason();
        String note = request == null ? null : Strings.trimToNull(request.note());
        BigDecimal requestedQty = request == null ? null : request.qty();
        RawLotDiscardReason reason = RawMaterialStockService.parseDiscardReason(reasonCode, note);
        Long actorId = actor == null ? null : actor.id();
        AppUser user = actorId == null ? null : userRepository.findById(actorId).orElse(null);

        RawMaterialLot lot = lotRepository
                .findById(lotId)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy lô nguyên liệu"));
        LocalDate today = LocalDate.now(clock.withZone(VN));
        boolean expired = RawMaterialStockService.isLotExpired(lot, today);
        if (!expired && requestedQty == null) {
            throw ApiException.badRequest("Lô còn hạn: nhập số lượng cần bỏ");
        }
        BigDecimal qty = RawMaterialStockService.discardQty(lot, reason, requestedQty, today);
        if (requestRepository.existsByLot_IdAndStatus(lotId, ApprovalStatus.PENDING)) {
            throw ApiException.conflict("Lô " + lot.getLotCode() + " đang có yêu cầu bỏ chờ Chủ duyệt");
        }

        if (canApprove(actor)) {
            RawMaterialLot after = rawMaterialStockService.discard(lotId, reason.name(), note, qty, user);
            auditLogService.record(actorId, "discard", "raw_material_lot", lotId, detail(qty, reason, note));
            return new RawLotDiscardResponse(false, null, RawMaterialLotResponse.from(after));
        }

        RawLotDiscardApproval pending = new RawLotDiscardApproval();
        pending.setLot(lot);
        pending.setQty(qty);
        pending.setReason(reason.name().toLowerCase(Locale.ROOT));
        pending.setNote(note);
        pending.setStatus(ApprovalStatus.PENDING);
        pending.setRequestedBy(user);
        RawLotDiscardApproval saved = requestRepository.saveAndFlush(pending);

        openApprovalTask(saved, lot, reason, user);
        auditLogService.record(actorId, "request_discard", "raw_material_lot", lotId, detail(qty, reason, note));
        return new RawLotDiscardResponse(true, saved.getId(), null);
    }

    /** Gọi từ {@link com.hbsisms.feature.approval.ApprovalService} khi Chủ quyết định. Chỉ trừ tồn khi duyệt. */
    @Transactional
    public void applyDecision(Long requestId, boolean approved, AppUser actor, String reviewNote) {
        RawLotDiscardApproval pending = requestRepository
                .findDetailedById(requestId)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy yêu cầu bỏ lô"));
        if (pending.getStatus() != ApprovalStatus.PENDING) {
            throw ApiException.conflict("Yêu cầu bỏ lô không còn ở trạng thái chờ duyệt");
        }

        pending.setStatus(approved ? ApprovalStatus.APPROVED : ApprovalStatus.REJECTED);
        pending.setReviewedBy(actor);
        pending.setReviewedAt(Instant.now(clock));
        pending.setReviewNote(Strings.trimToNull(reviewNote));
        requestRepository.save(pending);

        if (approved) {
            Long lotId = pending.getLot().getId();
            Long actorId = actor == null ? null : actor.getId();
            rawMaterialStockService.discard(lotId, pending.getReason(), pending.getNote(), pending.getQty(), actor);
            auditLogService.record(
                    actorId,
                    "discard",
                    "raw_material_lot",
                    lotId,
                    detail(pending.getQty(), RawLotDiscardReason.fromCode(pending.getReason()), pending.getNote()));
        }
    }

    /** Link từ việc duyệt: tab Nguyên liệu, mở sẵn danh sách lô của nguyên liệu đó và tô sáng lô cần bỏ. */
    public String linkOf(Long requestId) {
        return requestRepository
                .findDetailedById(requestId)
                .map(r -> {
                    RawMaterial material = r.getLot().getRawMaterial();
                    return "/receipts?tab=raw&q=" + URLEncoder.encode(material.getCode(), StandardCharsets.UTF_8)
                            + "&material=" + material.getId() + "&lot=" + r.getLot().getId();
                })
                .orElse("/receipts?tab=raw");
    }

    static boolean canApprove(AuthUser actor) {
        return actor != null && actor.permissions() != null && actor.permissions().contains(APPROVE_PERMISSION);
    }

    private void openApprovalTask(
            RawLotDiscardApproval pending, RawMaterialLot lot, RawLotDiscardReason reason, AppUser requester) {
        RawMaterial material = lot.getRawMaterial();
        String unit = material.getUnit() == null ? "" : " " + material.getUnit();
        String title = "Bỏ lô NVL " + lot.getLotCode() + ": −" + pending.getQty().stripTrailingZeros().toPlainString()
                + unit + " " + material.getName() + " — " + reason.label()
                + (pending.getNote() == null ? "" : " · " + pending.getNote());

        ApprovalTask task = new ApprovalTask();
        task.setApprovalType(ApprovalType.RAW_LOT_DISCARD);
        task.setRefType(REF_TYPE);
        task.setRefId(pending.getId());
        task.setTitle(title.length() > 200 ? title.substring(0, 199) + "…" : title);
        task.setStatus(ApprovalStatus.PENDING);
        task.setRequestedBy(requester);
        approvalTaskRepository.save(task);
        ownerNotifier.notifyOwners("approval", "Có việc chờ duyệt", task.getTitle(), "/approvals");
    }

    private static Map<String, Object> detail(BigDecimal qty, RawLotDiscardReason reason, String note) {
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("qty", qty);
        detail.put("reason", reason.name().toLowerCase(Locale.ROOT));
        if (note != null) {
            detail.put("note", note);
        }
        return detail;
    }
}
