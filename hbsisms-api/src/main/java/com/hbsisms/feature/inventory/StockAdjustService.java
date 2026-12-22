package com.hbsisms.feature.inventory;

import com.hbsisms.common.exception.ApiException;
import com.hbsisms.common.text.Strings;
import com.hbsisms.feature.approval.ApprovalStatus;
import com.hbsisms.feature.approval.ApprovalTask;
import com.hbsisms.feature.approval.ApprovalTaskRepository;
import com.hbsisms.feature.approval.ApprovalType;
import com.hbsisms.feature.inventory.dto.AdjustStockRequest;
import com.hbsisms.feature.inventory.dto.AdjustStockResponse;
import com.hbsisms.feature.system.AuditLogService;
import com.hbsisms.feature.system.OwnerNotifier;
import com.hbsisms.feature.user.AppUser;
import com.hbsisms.feature.user.UserRepository;
import com.hbsisms.security.AuthUser;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Điều chỉnh tồn một dòng tồn (lô × vị trí). Người có quyền duyệt (Chủ / Quản trị) điều chỉnh ngay;
 * nhân viên kho chỉ tạo yêu cầu chờ Chủ duyệt, tồn chưa đổi cho tới khi được duyệt.
 */
@Service
@Transactional(readOnly = true)
public class StockAdjustService {

    public static final String REF_TYPE = "stock_adjust";
    static final String APPROVE_PERMISSION = "approve";

    private final StockService stockService;
    private final StockRepository stockRepository;
    private final StockAdjustRequestRepository requestRepository;
    private final ApprovalTaskRepository approvalTaskRepository;
    private final UserRepository userRepository;
    private final AuditLogService auditLogService;
    private final OwnerNotifier ownerNotifier;

    public StockAdjustService(
            StockService stockService,
            StockRepository stockRepository,
            StockAdjustRequestRepository requestRepository,
            ApprovalTaskRepository approvalTaskRepository,
            UserRepository userRepository,
            AuditLogService auditLogService,
            OwnerNotifier ownerNotifier) {
        this.stockService = stockService;
        this.stockRepository = stockRepository;
        this.requestRepository = requestRepository;
        this.approvalTaskRepository = approvalTaskRepository;
        this.userRepository = userRepository;
        this.auditLogService = auditLogService;
        this.ownerNotifier = ownerNotifier;
    }

    /** @return {@code null} khi đã điều chỉnh ngay; ngược lại là yêu cầu đang chờ duyệt. */
    @Transactional
    public AdjustStockResponse submit(AdjustStockRequest request, AuthUser actor) {
        Long actorId = actor == null ? null : actor.id();
        int delta = request.qtyDelta();
        String reason = Strings.trimToNull(request.note());
        if (delta == 0) {
            throw ApiException.badRequest("Số lượng điều chỉnh phải khác 0");
        }
        if (reason == null) {
            throw ApiException.badRequest("Vui lòng nhập lý do điều chỉnh");
        }

        if (canApprove(actor)) {
            stockService.adjustByStockId(request.stockId(), delta, reason, actorId);
            auditLogService.record(actorId, "adjust", "stock", request.stockId(), detail(delta, reason));
            return null;
        }

        Stock stock = stockRepository
                .findWithDetailsById(request.stockId())
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy dòng tồn"));
        if (delta < 0 && -delta > stock.getQtyAvailable()) {
            throw ApiException.conflict("Không trừ quá " + stock.getQtyAvailable() + " khay khả dụng");
        }
        AppUser requester = actorId == null ? null : userRepository.findById(actorId).orElse(null);

        StockAdjustRequest adjust = new StockAdjustRequest();
        adjust.setStock(stock);
        adjust.setQtyDelta(delta);
        adjust.setReason(reason);
        adjust.setStatus(ApprovalStatus.PENDING);
        adjust.setRequestedBy(requester);
        StockAdjustRequest saved = requestRepository.saveAndFlush(adjust);

        openApprovalTask(saved, requester);
        auditLogService.record(actorId, "request_adjust", "stock", stock.getId(), detail(delta, reason));
        return new AdjustStockResponse(true, saved.getId());
    }

    /** Gọi từ {@link com.hbsisms.feature.approval.ApprovalService} khi Chủ quyết định. Chỉ đổi tồn khi duyệt. */
    @Transactional
    public void applyDecision(Long requestId, boolean approved, AppUser actor, String note) {
        StockAdjustRequest adjust = requestRepository
                .findDetailedById(requestId)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy yêu cầu điều chỉnh tồn"));
        if (adjust.getStatus() != ApprovalStatus.PENDING) {
            throw ApiException.conflict("Yêu cầu điều chỉnh tồn không còn ở trạng thái chờ duyệt");
        }

        adjust.setStatus(approved ? ApprovalStatus.APPROVED : ApprovalStatus.REJECTED);
        adjust.setReviewedBy(actor);
        adjust.setReviewedAt(Instant.now());
        adjust.setReviewNote(Strings.trimToNull(note));
        requestRepository.save(adjust);

        if (approved) {
            Stock stock = adjust.getStock();
            Long actorId = actor == null ? null : actor.getId();
            stockService.adjust(
                    StockMutation.of(
                            stock.getVariant().getId(),
                            stock.getLot().getId(),
                            stock.getLocation().getId(),
                            Math.abs(adjust.getQtyDelta()),
                            REF_TYPE,
                            adjust.getId(),
                            adjust.getReason(),
                            actorId),
                    adjust.getQtyDelta());
            auditLogService.record(actorId, "adjust", "stock", stock.getId(), detail(adjust.getQtyDelta(), adjust.getReason()));
        }
    }

    static boolean canApprove(AuthUser actor) {
        return actor != null && actor.permissions() != null && actor.permissions().contains(APPROVE_PERMISSION);
    }

    private void openApprovalTask(StockAdjustRequest adjust, AppUser requester) {
        Stock stock = adjust.getStock();
        String sign = adjust.getQtyDelta() > 0 ? "+" : "";
        String title = "Điều chỉnh tồn " + stock.getLot().getLotCode() + ": " + sign + adjust.getQtyDelta()
                + " khay " + stock.getVariant().getSku() + " — " + adjust.getReason();

        ApprovalTask task = new ApprovalTask();
        task.setApprovalType(ApprovalType.STOCK_ADJUST);
        task.setRefType(REF_TYPE);
        task.setRefId(adjust.getId());
        task.setTitle(title.length() > 200 ? title.substring(0, 199) + "…" : title);
        task.setStatus(ApprovalStatus.PENDING);
        task.setRequestedBy(requester);
        approvalTaskRepository.save(task);
        ownerNotifier.notifyOwners("approval", "Có việc chờ duyệt", task.getTitle(), "/approvals");
    }

    private static Map<String, Object> detail(int delta, String reason) {
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("qtyDelta", delta);
        detail.put("note", reason);
        return detail;
    }
}
