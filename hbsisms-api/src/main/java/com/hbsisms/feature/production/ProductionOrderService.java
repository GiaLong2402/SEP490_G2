package com.hbsisms.feature.production;

import com.hbsisms.common.exception.ApiException;
import com.hbsisms.common.text.Strings;
import com.hbsisms.common.web.PageRequests;
import com.hbsisms.common.web.PageResponse;
import com.hbsisms.feature.catalog.PackSizes;
import com.hbsisms.feature.catalog.Product;
import com.hbsisms.feature.catalog.ProductRepository;
import com.hbsisms.feature.catalog.ProductVariant;
import com.hbsisms.feature.catalog.ProductVariantRepository;
import com.hbsisms.feature.costing.CostingService;
import com.hbsisms.feature.inventory.GoodsReceipt;
import com.hbsisms.feature.inventory.GoodsReceiptService;
import com.hbsisms.feature.inventory.RawMaterial;
import com.hbsisms.feature.inventory.RawMaterialLot;
import com.hbsisms.feature.inventory.RawMaterialStockService;
import com.hbsisms.feature.inventory.dto.FinishedPutAwayResponse;
import com.hbsisms.feature.production.dto.FinishedPackInput;
import com.hbsisms.feature.production.dto.PlannedPackResponse;
import com.hbsisms.feature.production.dto.ProductionLeftoverInput;
import com.hbsisms.feature.production.dto.ProductionLeftoverResponse;
import com.hbsisms.feature.production.dto.ProductionOrderCompleteRequest;
import com.hbsisms.feature.production.dto.ProductionOrderCreateRequest;
import com.hbsisms.feature.production.dto.ProductionOrderMaterialLineResponse;
import com.hbsisms.feature.production.dto.ProductionOrderResponse;
import com.hbsisms.feature.production.dto.ProductionOrderUpdateRequest;
import com.hbsisms.feature.production.dto.TrayPriceResponse;
import com.hbsisms.feature.realtime.RealtimeEventService;
import com.hbsisms.feature.role.DefaultRoles;
import com.hbsisms.feature.system.AppConfigService;
import com.hbsisms.feature.system.AuditLogService;
import com.hbsisms.feature.system.BusinessCodeService;
import com.hbsisms.feature.system.NotificationService;
import com.hbsisms.feature.system.OwnerNotifier;
import com.hbsisms.feature.system.StaffNotifier;
import com.hbsisms.feature.user.AppUser;
import com.hbsisms.feature.user.UserRepository;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class ProductionOrderService {

    public static final String REF_TYPE = "production_order";
    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");

    private final ProductionOrderRepository productionOrderRepository;
    private final ProductionOrderMaterialLineRepository materialLineRepository;
    private final ProductionOrderPlannedPackRepository plannedPackRepository;
    private final ProductionLeftoverRepository leftoverRepository;
    private final MaterialIssueLineRepository materialIssueLineRepository;
    private final ProductRepository productRepository;
    private final ProductVariantRepository productVariantRepository;
    private final BomExplosionService bomExplosionService;
    private final MaterialIssueService materialIssueService;
    private final GoodsReceiptService goodsReceiptService;
    private final RawMaterialStockService rawMaterialStockService;
    private final CostingService costingService;
    private final BusinessCodeService businessCodeService;
    private final AppConfigService appConfigService;
    private final AuditLogService auditLogService;
    private final UserRepository userRepository;
    private final Clock clock;
    private RealtimeEventService realtimeEvents;
    private OwnerNotifier ownerNotifier;
    private StaffNotifier staffNotifier;
    private NotificationService notificationService;

    @Autowired
    void setRealtimeEventService(RealtimeEventService realtimeEvents) {
        this.realtimeEvents = realtimeEvents;
    }

    @Autowired
    void setOwnerNotifier(OwnerNotifier ownerNotifier) {
        this.ownerNotifier = ownerNotifier;
    }

    @Autowired
    void setStaffNotifier(StaffNotifier staffNotifier) {
        this.staffNotifier = staffNotifier;
    }

    @Autowired
    void setNotificationService(NotificationService notificationService) {
        this.notificationService = notificationService;
    }

    private void emitProduction(Long productionOrderId) {
        if (realtimeEvents != null) {
            realtimeEvents.productionUpdated(productionOrderId);
        }
    }

    public ProductionOrderService(
            ProductionOrderRepository productionOrderRepository,
            ProductionOrderMaterialLineRepository materialLineRepository,
            ProductionOrderPlannedPackRepository plannedPackRepository,
            ProductionLeftoverRepository leftoverRepository,
            MaterialIssueLineRepository materialIssueLineRepository,
            ProductRepository productRepository,
            ProductVariantRepository productVariantRepository,
            BomExplosionService bomExplosionService,
            MaterialIssueService materialIssueService,
            GoodsReceiptService goodsReceiptService,
            RawMaterialStockService rawMaterialStockService,
            CostingService costingService,
            BusinessCodeService businessCodeService,
            AppConfigService appConfigService,
            AuditLogService auditLogService,
            UserRepository userRepository,
            Clock clock) {
        this.productionOrderRepository = productionOrderRepository;
        this.materialLineRepository = materialLineRepository;
        this.plannedPackRepository = plannedPackRepository;
        this.leftoverRepository = leftoverRepository;
        this.materialIssueLineRepository = materialIssueLineRepository;
        this.productRepository = productRepository;
        this.productVariantRepository = productVariantRepository;
        this.bomExplosionService = bomExplosionService;
        this.materialIssueService = materialIssueService;
        this.goodsReceiptService = goodsReceiptService;
        this.rawMaterialStockService = rawMaterialStockService;
        this.costingService = costingService;
        this.businessCodeService = businessCodeService;
        this.appConfigService = appConfigService;
        this.auditLogService = auditLogService;
        this.userRepository = userRepository;
        this.clock = clock;
    }

    public PageResponse<ProductionOrderResponse> list(String q, String statusCode, int page, int pageSize) {
        ProductionOrderStatus status = null;
        if (statusCode != null && !statusCode.isBlank()) {
            try {
                status = ProductionOrderStatus.fromCode(statusCode);
            } catch (IllegalArgumentException ex) {
                throw ApiException.badRequest(ex.getMessage());
            }
        }
        String query = q == null || q.isBlank() ? null : q.trim();
        Page<ProductionOrder> result = productionOrderRepository.search(
                query, status, PageRequests.of(page, pageSize, Sort.by(Sort.Direction.DESC, "id")));
        return PageResponse.from(result.map(this::toResponse));
    }

    /** Lệnh chờ Chủ duyệt: bản nháp và báo làm xong có hàng hỏng, lệnh tạo trước đứng trước. */
    public PageResponse<ProductionOrderResponse> listAwaitingApproval(String q, int page, int pageSize) {
        Page<ProductionOrder> result = productionOrderRepository.searchAwaitingApproval(
                Strings.trimToNull(q), PageRequests.of(page, pageSize, Sort.by(Sort.Direction.ASC, "id")));
        return PageResponse.from(result.map(this::toResponse));
    }

    /**
     * Mở lệnh: đồng bộ lại estimated = NVL + VT nếu đã khóa khay (lệnh cũ / preorder từng thiếu VT).
     */
    @Transactional
    public ProductionOrderResponse get(Long id) {
        ProductionOrder order = requireOrder(id);
        // JPQL heal clear persistence context → phải load lại trước toResponse.
        if (healInProgressAfterIssuedMaterials(order)) {
            order = requireOrder(id);
        }
        realignEstimatedMaterialCost(order);
        return toResponse(order);
    }

    /**
     * Phiếu xuất đã xong mà lệnh còn APPROVED → đẩy IN_PROGRESS (lệch Hibernate OneToOne cũ).
     *
     * @return true nếu đã chạy JPQL (persistence context bị clear)
     */
    private boolean healInProgressAfterIssuedMaterials(ProductionOrder order) {
        if (order.getStatus() != ProductionOrderStatus.APPROVED) {
            return false;
        }
        MaterialIssue issue = order.getMaterialIssue();
        if (issue == null || issue.getStatus() != MaterialIssueStatus.COMPLETED) {
            return false;
        }
        BigDecimal cost = order.getActualMaterialCost() == null ? BigDecimal.ZERO : order.getActualMaterialCost();
        int advanced = productionOrderRepository.markInProgressAfterMaterialIssue(order.getId(), cost);
        if (advanced > 0) {
            emitProduction(order.getId());
            return true;
        }
        return false;
    }

    @Transactional
    public ProductionOrderResponse create(ProductionOrderCreateRequest request, Long actorId) {
        Product product = productRepository
                .findById(request.productId())
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy sản phẩm"));
        if (!product.isActive()) {
            throw ApiException.badRequest("Sản phẩm đã ngừng kinh doanh");
        }
        requireKgEquivalent(request.plannedQty());
        BomExplosionService.ExplosionResult explosion =
                bomExplosionService.explode(product.getId(), request.plannedQty());
        AppUser actor = actorId == null ? null : userRepository.findById(actorId).orElse(null);

        ProductionOrder order = new ProductionOrder();
        order.setCode(businessCodeService.nextProductionOrderCode());
        order.setProduct(product);
        order.setPlannedQty(request.plannedQty());
        order.setPlannedDueDate(request.plannedDueDate());
        order.setNote(blankToNull(request.note()));
        order.setEstimatedProductionCost(request.estimatedProductionCost());
        order.setStatus(ProductionOrderStatus.DRAFT);
        order.setCreatedBy(actor);
        order.replaceMaterialLines(explosion.lines());
        applyPlannedPacks(order, request.packs(), request.variantId(), false);
        refreshEstimatedMaterialCost(order, explosion);
        requirePackagingStock(order);

        ProductionOrder saved = productionOrderRepository.save(order);
        Map<String, Object> detail = new HashMap<>();
        detail.put("code", saved.getCode());
        detail.put("status", ProductionOrderStatus.DRAFT.code());
        detail.put("plannedQty", saved.getPlannedQty());
        detail.put("productId", product.getId());
        detail.put("plannedPackCount", saved.getPlannedPacks().size());
        auditLogService.record(actorId, "create", REF_TYPE, saved.getId(), detail);
        emitProduction(saved.getId());
        notifyDraftAwaitingApproval(saved, actor, false);
        return toResponse(saved);
    }

    @Transactional
    public ProductionOrderResponse update(Long id, ProductionOrderUpdateRequest request, Long actorId) {
        ProductionOrder order = requireOrder(id);
        if (order.getStatus() != ProductionOrderStatus.DRAFT) {
            throw ApiException.conflict("Chỉ sửa được lệnh đang ở trạng thái bản nháp");
        }
        boolean packLocked = isPackLocked(order);
        BigDecimal plannedQty = request.plannedQty();
        if (packLocked) {
            if (plannedQty == null
                    || order.getPlannedQty() == null
                    || plannedQty.compareTo(order.getPlannedQty()) != 0) {
                throw ApiException.badRequest(
                        "Lệnh từ đơn đặt trước — không đổi số lượng / quy cách đã khóa");
            }
            if (request.variantId() != null
                    && order.getFinishedVariant() != null
                    && !request.variantId().equals(order.getFinishedVariant().getId())) {
                throw ApiException.badRequest(
                        "Lệnh từ đơn đặt trước — không đổi quy cách đã khóa");
            }
            ensurePlannedPacksForLockedOrder(order);
        } else {
            requireKgEquivalent(plannedQty);
            order.setPlannedQty(plannedQty);
            applyPlannedPacks(order, request.packs(), request.variantId(), false);
        }
        validatePlannedDueForPreorder(order, request.plannedDueDate());
        BomExplosionService.ExplosionResult explosion =
                bomExplosionService.explode(order.getProduct().getId(), order.getPlannedQty());
        order.setPlannedDueDate(request.plannedDueDate());
        order.setNote(blankToNull(request.note()));
        order.setEstimatedProductionCost(request.estimatedProductionCost());
        order.replaceMaterialLines(explosion.lines());
        refreshEstimatedMaterialCost(order, explosion);
        requirePackagingStock(order);
        Map<String, Object> detail = new HashMap<>();
        detail.put("code", order.getCode());
        detail.put("status", order.getStatus().code());
        detail.put("plannedQty", order.getPlannedQty());
        auditLogService.record(actorId, "update", REF_TYPE, order.getId(), detail);
        emitProduction(order.getId());
        AppUser actor = actorId == null ? null : userRepository.findById(actorId).orElse(null);
        notifyDraftAwaitingApproval(order, actor, true);
        return toResponse(order);
    }

    /** Task 49: duyệt lệnh + tự sinh phiếu xuất NVL PENDING. */
    @Transactional
    public ProductionOrderResponse approve(Long id, Long actorId) {
        ProductionOrder order = requireOrder(id);
        if (order.getStatus() != ProductionOrderStatus.DRAFT) {
            throw ApiException.conflict("Chỉ duyệt được lệnh đang ở trạng thái bản nháp");
        }
        validatePlannedDueForPreorder(order, order.getPlannedDueDate());
        ensurePlannedPacksForLockedOrder(order);
        if (!order.hasPlannedPacks()) {
            throw ApiException.badRequest(
                    "Chưa khóa quy cách khay (1 kg / 0,5 kg) — chọn ở bước kế hoạch trước khi duyệt");
        }
        BomExplosionService.ExplosionResult explosion =
                bomExplosionService.explode(order.getProduct().getId(), order.getPlannedQty());
        order.replaceMaterialLines(explosion.lines());
        refreshEstimatedMaterialCost(order, explosion);

        if (explosion.lines().isEmpty()) {
            throw ApiException.badRequest(
                    "BOM chưa có nguyên liệu theo kg — bổ sung định mức (cá, mực…) trước khi duyệt");
        }
        if (!order.allMaterialsSufficient()) {
            throw ApiException.conflict("Không đủ nguyên liệu (theo kg) để duyệt lệnh sản xuất");
        }
        requirePackagingStock(order);

        AppUser actor = actorId == null ? null : userRepository.findById(actorId).orElse(null);
        order.setStatus(ProductionOrderStatus.APPROVED);
        order.setApprovedAt(Instant.now());
        order.setApprovedBy(actor);
        materialIssueService.createPendingFromOrder(order, actorId);
        Map<String, Object> detail = new HashMap<>();
        detail.put("code", order.getCode());
        detail.put("status", ProductionOrderStatus.APPROVED.code());
        detail.put("plannedQty", order.getPlannedQty());
        auditLogService.record(actorId, "approve", REF_TYPE, order.getId(), detail);
        emitProduction(order.getId());
        notifyProductionApproved(order, actor);
        return toResponse(order);
    }

    @Transactional
    public ProductionOrderResponse cancel(Long id, String reason, Long actorId) {
        ProductionOrder order = requireOrder(id);
        if (order.getStatus() == ProductionOrderStatus.CANCELLED) {
            return toResponse(order);
        }
        if (order.getStatus() != ProductionOrderStatus.DRAFT
                && order.getStatus() != ProductionOrderStatus.APPROVED) {
            throw ApiException.conflict("Không thể hủy lệnh ở trạng thái hiện tại");
        }
        if (order.isNeededBySalesOrder()) {
            throw ApiException.conflict(
                    "Lệnh gắn với đơn " + order.getSalesOrder().getCode() + ", không thể hủy");
        }
        ProductionOrderStatus previous = order.getStatus();
        AppUser actor = actorId == null ? null : userRepository.findById(actorId).orElse(null);
        if (previous == ProductionOrderStatus.APPROVED && !isOwnerOrAdmin(actor)) {
            throw ApiException.forbidden("Chỉ Chủ cửa hàng / Admin được hủy lệnh đã duyệt");
        }
        MaterialIssue issue = order.getMaterialIssue();
        if (issue != null && issue.getStatus() == MaterialIssueStatus.COMPLETED) {
            throw ApiException.conflict("Phiếu xuất NVL đã hoàn thành — không thể hủy lệnh");
        }
        String why = Strings.trimToNull(reason);
        if (why == null) {
            throw ApiException.badRequest("Vui lòng ghi lý do hủy lệnh");
        }
        if (QuickReasons.missingNote(why, QuickReasons.CANCEL_ORDER)) {
            throw ApiException.badRequest("Vui lòng ghi chú thêm cho lý do hủy lệnh");
        }
        materialIssueService.cancelIfPending(issue);
        order.setStatus(ProductionOrderStatus.CANCELLED);
        order.setCancelReason(why);
        order.setCancelledBy(actor);
        order.setCancelledAt(clock.instant());
        Map<String, Object> detail = new HashMap<>();
        detail.put("code", order.getCode());
        detail.put("status", ProductionOrderStatus.CANCELLED.code());
        detail.put("previousStatus", previous.code());
        detail.put("reason", why);
        auditLogService.record(actorId, "cancel", REF_TYPE, order.getId(), detail);
        emitProduction(order.getId());
        notifyProductionCancelled(order, actor, previous);
        return toResponse(order);
    }

    /**
     * Task 51: báo hoàn thành SX + leftover -TL + sinh phiếu nhập TP Pending.
     * Có khay hỏng: vẫn ghi lý do + ảnh minh chứng rồi tạo phiếu nhập phần đạt ngay
     * (không chờ Chủ duyệt — hướng vận hành A). {@link #reviewDefect} giữ cho lệnh cũ còn PENDING.
     * Đạt = 0 và hỏng = kế hoạch → COMPLETED ngay, không tạo phiếu nhập TP / không trừ VT đóng gói.
     * Đã có finishedReceipt → trả detail (idempotent).
     */
    @Transactional
    public ProductionOrderResponse complete(Long id, ProductionOrderCompleteRequest request, Long actorId) {
        if (request == null || request.actualQty() == null || request.actualQty().signum() < 0) {
            throw ApiException.badRequest("Số lượng thành phẩm không hợp lệ");
        }
        ProductionOrder order = productionOrderRepository
                .findByIdForUpdate(id)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy lệnh sản xuất"));

        if (order.getFinishedReceipt() != null
                || order.getStatus() == ProductionOrderStatus.AWAITING_RECEIPT
                || order.getStatus() == ProductionOrderStatus.COMPLETED) {
            return toResponse(requireOrder(id));
        }
        // Heal: phiếu TP đã tạo (double-click) nhưng lệnh chưa gắn / chưa đổi status.
        if (order.getStatus() == ProductionOrderStatus.IN_PROGRESS) {
            GoodsReceipt orphan = goodsReceiptService.findByProductionOrderId(id).orElse(null);
            if (orphan != null) {
                order.setFinishedReceipt(orphan);
                order.setStatus(ProductionOrderStatus.AWAITING_RECEIPT);
                productionOrderRepository.save(order);
                emitProduction(order.getId());
                return toResponse(requireOrder(id));
            }
        }
        if (order.getStatus() != ProductionOrderStatus.IN_PROGRESS) {
            throw ApiException.conflict("Chỉ báo hoàn thành khi lệnh đang sản xuất (đã xuất NVL)");
        }
        MaterialIssue issue = order.getMaterialIssue();
        if (issue == null || issue.getStatus() != MaterialIssueStatus.COMPLETED) {
            throw ApiException.conflict("Phiếu xuất NVL chưa hoàn thành — không thể báo hoàn thành");
        }
        AppUser actor = actorId == null ? null : userRepository.findById(actorId).orElse(null);
        LocalDate today = LocalDate.now(clock.withZone(VN));
        FinishPlan plan = planFinish(order, request, finishedDateOf(order, issue, request, today));
        // Bỏ cổng chờ duyệt hỏng: clear trạng thái review cũ (nếu có) rồi finish luôn.
        clearDefectReview(order);
        return finish(order, issue, request.leftovers(), plan, actor, actorId, today);
    }

    /** Số liệu báo làm xong đã kiểm tra — chưa ghi gì vào lệnh. */
    private record FinishPlan(
            BigDecimal actualQty,
            LocalDate finishedDate,
            /** null = không có hàng hỏng. */
            BigDecimal defectQty,
            String defectReason,
            List<String> defectProofs,
            List<GoodsReceiptService.FinishedPackLine> packs) {

        boolean hasDefect() {
            return defectQty != null;
        }

        BigDecimal physicalTrays() {
            return packs.stream()
                    .map(GoodsReceiptService.FinishedPackLine::qty)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
        }
    }

    private FinishPlan planFinish(
            ProductionOrder order, ProductionOrderCompleteRequest request, LocalDate finishedDate) {
        // Lệnh tạo trước khi estimate gồm VT: chỉnh lại trước khi so kế hoạch / thực tế.
        realignEstimatedMaterialCost(order);

        BigDecimal planned = order.getPlannedQty();
        BigDecimal defect = request.defectQty() != null && request.defectQty().signum() > 0
                ? request.defectQty()
                : null;
        String defectReason = null;
        List<String> proofs = List.of();

        // Toàn bộ hỏng: đạt = 0, hỏng = kế hoạch → không đóng gói / không phiếu nhập TP.
        if (request.actualQty().signum() == 0) {
            if (defect == null) {
                throw ApiException.badRequest(
                        "Khi không có khay đạt, phải báo số khay hỏng bằng kế hoạch");
            }
            requireKgEquivalent(defect);
            if (planned == null || defect.compareTo(planned) != 0) {
                throw ApiException.badRequest(
                        "Khi đạt = 0, số hỏng phải bằng kế hoạch ("
                                + (planned == null
                                        ? "?"
                                        : planned.stripTrailingZeros().toPlainString())
                                + " khay)");
            }
            defectReason = Strings.trimToNull(request.defectReason());
            if (defectReason == null) {
                throw ApiException.badRequest("Vui lòng nhập lý do hàng hỏng");
            }
            proofs = normalizeDefectProofUrls(request.defectProofImageUrls());
            if (proofs.isEmpty()) {
                throw ApiException.badRequest("Vui lòng tải ít nhất một ảnh minh chứng khay hỏng");
            }
            return new FinishPlan(
                    BigDecimal.ZERO, finishedDate, defect, defectReason, proofs, List.of());
        }

        requireKgEquivalent(request.actualQty());
        if (planned != null && request.actualQty().compareTo(planned) > 0) {
            throw ApiException.badRequest(
                    "Số khay đạt không được vượt kế hoạch ("
                            + planned.stripTrailingZeros().toPlainString()
                            + " khay)");
        }
        if (defect != null) {
            requireKgEquivalent(defect);
            if (planned != null && request.actualQty().add(defect).compareTo(planned) > 0) {
                throw ApiException.badRequest(
                        "Tổng khay đạt + hỏng không được vượt kế hoạch ("
                                + planned.stripTrailingZeros().toPlainString()
                                + " khay)");
            }
            defectReason = Strings.trimToNull(request.defectReason());
            if (defectReason == null) {
                throw ApiException.badRequest("Vui lòng nhập lý do hàng hỏng");
            }
            proofs = normalizeDefectProofUrls(request.defectProofImageUrls());
            if (proofs.isEmpty()) {
                throw ApiException.badRequest("Vui lòng tải ít nhất một ảnh minh chứng khay hỏng");
            }
        }

        List<GoodsReceiptService.FinishedPackLine> packs = resolveFinishedPacks(order, request);
        // Số đạt = quy đổi khay 1 kg: 1×1kg + 2×0,5kg = 2 đạt (không đếm số khay vật lý).
        BigDecimal packWeightKg = BigDecimal.ZERO;
        for (GoodsReceiptService.FinishedPackLine pack : packs) {
            packWeightKg = packWeightKg.add(PackSizes.trayWeightKg(pack.variant()).multiply(pack.qty()));
        }
        if (packWeightKg.compareTo(request.actualQty()) != 0) {
            throw ApiException.badRequest(
                    "Khối lượng đóng gói ("
                            + packWeightKg.stripTrailingZeros().toPlainString()
                            + " kg quy đổi) phải bằng số khay đạt ("
                            + request.actualQty().stripTrailingZeros().toPlainString()
                            + "). Ví dụ đạt 2 → 1 khay 1 kg + 2 khay 0,5 kg");
        }
        return new FinishPlan(request.actualQty(), finishedDate, defect, defectReason, proofs, packs);
    }

    private static LocalDate finishedDateOf(
            ProductionOrder order, MaterialIssue issue, ProductionOrderCompleteRequest request, LocalDate today) {
        // Lệnh từ đơn đặt trước: ngày làm xong = hôm nay, không cho client sửa / backdate.
        if (isPackLocked(order) || request.finishedDate() == null) {
            return today;
        }
        LocalDate finished = request.finishedDate();
        if (finished.isAfter(today)) {
            throw ApiException.badRequest("Ngày làm xong không được sau hôm nay");
        }
        LocalDate issuedOn = issue.getCompletedAt() == null
                ? null
                : LocalDate.ofInstant(issue.getCompletedAt(), VN);
        if (issuedOn != null && finished.isBefore(issuedOn)) {
            throw ApiException.badRequest(
                    "Ngày làm xong không được trước ngày xuất nguyên liệu ("
                            + issuedOn
                            + ")");
        }
        return finished;
    }

    /** Ghi kết quả, trừ vật tư đóng gói và tạo phiếu nhập thành phẩm chờ (hoặc COMPLETED nếu toàn hỏng). */
    private ProductionOrderResponse finish(
            ProductionOrder order,
            MaterialIssue issue,
            List<ProductionLeftoverInput> leftovers,
            FinishPlan plan,
            AppUser actor,
            Long actorId,
            LocalDate today) {
        order.setFinishedDate(plan.finishedDate());
        order.setDefectQty(plan.defectQty());
        order.setDefectReason(plan.defectReason());
        order.setDefectProofImageUrls(new ArrayList<>(plan.defectProofs()));
        order.setActualQty(plan.actualQty());
        // Mentor: chi phí SX chung = OH tháng lúc khóa sổ — không dùng ô tay trên lệnh.
        order.setActualProductionCost(BigDecimal.ZERO);
        if (!plan.packs().isEmpty()) {
            order.setFinishedVariant(plan.packs().stream()
                    .map(GoodsReceiptService.FinishedPackLine::variant)
                    .filter(PackSizes::isOneKg)
                    .findFirst()
                    .orElse(plan.packs().get(0).variant()));
        }

        applyLeftovers(order, issue, leftovers, actor, today);

        // Toàn bộ hỏng: không trừ VT đóng gói, không phiếu nhập TP — đóng lệnh luôn.
        if (plan.actualQty().signum() <= 0) {
            order.setStatus(ProductionOrderStatus.COMPLETED);
            productionOrderRepository.save(order);
            Map<String, Object> detail = new HashMap<>();
            detail.put("code", order.getCode());
            detail.put("status", ProductionOrderStatus.COMPLETED.code());
            detail.put("qty", plan.actualQty());
            detail.put("defectQty", plan.defectQty());
            detail.put("allDefect", true);
            auditLogService.record(actorId, "complete", REF_TYPE, order.getId(), detail);
            emitProduction(order.getId());
            return toResponse(requireOrder(order.getId()));
        }

        issuePackagingMaterials(order, issue, plan.physicalTrays(), actor);

        GoodsReceipt receipt = goodsReceiptService.createPendingFinishedFromProduction(
                order.getId(), order.getCode(), plan.packs(), actorId);
        order.setFinishedReceipt(receipt);
        order.setStatus(ProductionOrderStatus.AWAITING_RECEIPT);
        productionOrderRepository.save(order);
        Map<String, Object> detail = new HashMap<>();
        detail.put("code", order.getCode());
        detail.put("status", ProductionOrderStatus.AWAITING_RECEIPT.code());
        detail.put("qty", plan.actualQty());
        detail.put("packCount", plan.packs().size());
        detail.put("receiptCode", receipt.getCode());
        auditLogService.record(actorId, "complete", REF_TYPE, order.getId(), detail);
        emitProduction(order.getId());
        return toResponse(requireOrder(order.getId()));
    }

    /** Có hàng hỏng: giữ lại bản báo, cả lệnh chờ Chủ duyệt, chưa trừ kho hay tạo phiếu nhập. */
    private ProductionOrderResponse submitDefect(
            ProductionOrder order,
            MaterialIssue issue,
            List<ProductionLeftoverInput> leftovers,
            FinishPlan plan,
            AppUser actor,
            Long actorId,
            LocalDate today) {
        // Báo lỗi ngay cho kho, đừng để Chủ bấm duyệt mới vướng.
        checkLeftovers(issue, leftovers, today);
        requirePackagingLines(order, plan.physicalTrays());

        ProductionOrderCompleteRequest submission = new ProductionOrderCompleteRequest(
                plan.actualQty(),
                null,
                null,
                plan.finishedDate(),
                plan.defectQty(),
                plan.defectReason(),
                plan.defectProofs(),
                leftovers == null ? List.of() : leftovers,
                plan.packs().stream()
                        .map(pack -> new FinishedPackInput(pack.variant().getId(), pack.qty()))
                        .toList());
        if (order.getDefectReviewStatus() == DefectReviewStatus.REJECTED && order.getDefectSubmission() != null) {
            DefectResubmitRule.check(order.getDefectRejectReason(), order.getDefectSubmission(), submission);
        }
        order.setDefectSubmission(submission);
        order.setDefectReviewStatus(DefectReviewStatus.PENDING);
        order.setDefectSubmittedBy(actor);
        order.setDefectSubmittedAt(clock.instant());
        order.setDefectReviewedBy(null);
        order.setDefectReviewedAt(null);
        order.setDefectRejectReason(null);
        productionOrderRepository.save(order);

        auditLogService.record(actorId, "submit_defect", REF_TYPE, order.getId(), defectDetail(order));
        emitProduction(order.getId());
        if (ownerNotifier != null) {
            ownerNotifier.notifyOwners(
                    "production-defect",
                    "Hàng hỏng chờ duyệt",
                    displayName(actor, "Nhân viên kho") + " báo hỏng " + formatQty(plan.defectQty()) + " kg ở lệnh "
                            + order.getCode() + " · " + plan.defectReason(),
                    productionLink(order.getId()));
        }
        return toResponse(requireOrder(order.getId()));
    }

    /** Chủ duyệt → chạy tiếp đúng bản kho đã gửi. Từ chối (bắt buộc lý do) → kho sửa rồi gửi lại. */
    @Transactional
    public ProductionOrderResponse reviewDefect(Long id, boolean approved, String note, Long actorId) {
        ProductionOrder order = productionOrderRepository
                .findByIdForUpdate(id)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy lệnh sản xuất"));
        ProductionOrderCompleteRequest sent = order.getDefectSubmission();
        if (order.getStatus() != ProductionOrderStatus.IN_PROGRESS
                || order.getDefectReviewStatus() != DefectReviewStatus.PENDING
                || sent == null) {
            throw ApiException.conflict("Lệnh không còn chờ duyệt hàng hỏng");
        }
        String reason = Strings.trimToNull(note);
        if (!approved && reason == null) {
            throw ApiException.badRequest("Vui lòng ghi lý do từ chối");
        }
        if (!approved && DefectResubmitRule.missingNote(reason)) {
            throw ApiException.badRequest("Vui lòng ghi chú để kho biết cách xử lý");
        }
        AppUser reviewer = actorId == null ? null : userRepository.findById(actorId).orElse(null);
        AppUser submitter = order.getDefectSubmittedBy();
        order.setDefectReviewStatus(approved ? DefectReviewStatus.APPROVED : DefectReviewStatus.REJECTED);
        order.setDefectReviewedBy(reviewer);
        order.setDefectReviewedAt(clock.instant());
        order.setDefectRejectReason(approved ? null : reason);

        Map<String, Object> detail = defectDetail(order);
        if (reason != null) {
            detail.put("note", reason);
        }
        auditLogService.record(
                actorId, approved ? "approve_defect" : "reject_defect", REF_TYPE, order.getId(), detail);

        ProductionOrderResponse response;
        if (approved) {
            // Giữ ngày làm xong lúc kho gửi; người báo vẫn là nhân viên kho.
            response = finish(
                    order,
                    order.getMaterialIssue(),
                    sent.leftovers(),
                    planFinish(order, sent, sent.finishedDate()),
                    submitter,
                    submitter == null ? actorId : submitter.getId(),
                    LocalDate.now(clock.withZone(VN)));
        } else {
            productionOrderRepository.save(order);
            emitProduction(order.getId());
            response = toResponse(requireOrder(id));
        }
        notifyDefectReviewed(order, reviewer, submitter, approved, reason);
        return response;
    }

    private void notifyDefectReviewed(
            ProductionOrder order, AppUser reviewer, AppUser submitter, boolean approved, String reason) {
        String who = displayName(reviewer, "Chủ");
        String type = approved ? "production-defect-approved" : "production-defect-rejected";
        String title = approved ? "Hàng hỏng đã được duyệt" : "Hàng hỏng bị từ chối";
        String body = approved
                ? who + " đã duyệt hàng hỏng lệnh " + order.getCode() + ", có thể nhập kho thành phẩm"
                : who + " từ chối lệnh " + order.getCode() + ": " + reason + ". Sửa rồi gửi lại";
        String link = productionLink(order.getId());
        notifyWarehouseStaff(type, title, body, link);
        notifyCreatorExcludingActor(submitter, reviewer, type, title, body, link, true, false);
    }

    private static Map<String, Object> defectDetail(ProductionOrder order) {
        Map<String, Object> detail = new HashMap<>();
        detail.put("code", order.getCode());
        detail.put("qty", order.getDefectSubmission().actualQty());
        detail.put("defectQty", order.getDefectSubmission().defectQty());
        detail.put("defectReason", order.getDefectSubmission().defectReason());
        return detail;
    }

    private static void clearDefectReview(ProductionOrder order) {
        order.setDefectReviewStatus(null);
        order.setDefectSubmission(null);
        order.setDefectSubmittedBy(null);
        order.setDefectSubmittedAt(null);
        order.setDefectReviewedBy(null);
        order.setDefectReviewedAt(null);
        order.setDefectRejectReason(null);
    }

    /**
     * Đóng gói sau SX: nhiều quy cách (1 kg / 0,5 kg) hoặc một dòng theo {@code variantId}.
     * Mỗi dòng = số khay vật lý nguyên; tổng khối lượng quy đổi phải = {@code actualQty}.
     * Đã khóa pack lúc kế hoạch / đơn đặt trước: chỉ đúng các quy cách đã khóa.
     */
    private List<GoodsReceiptService.FinishedPackLine> resolveFinishedPacks(
            ProductionOrder order, ProductionOrderCompleteRequest request) {
        ensurePlannedPacksForLockedOrder(order);
        if (order.hasPlannedPacks()) {
            return resolvePacksFromPlan(order, request);
        }
        // Legacy: lệnh cũ chưa khóa pack lúc kế hoạch.
        List<FinishedPackInput> inputs = request.packs();
        if (inputs != null && !inputs.isEmpty()) {
            Set<Long> seen = new HashSet<>();
            List<GoodsReceiptService.FinishedPackLine> packs = new ArrayList<>();
            for (FinishedPackInput input : inputs) {
                if (input == null || input.qty() == null || input.qty().signum() <= 0) {
                    continue;
                }
                requireWholeTrays(input.qty());
                if (!seen.add(input.variantId())) {
                    throw ApiException.badRequest("Mỗi quy cách chỉ được khai báo một lần khi đóng gói");
                }
                ProductVariant variant = resolveFinishedVariant(order, input.variantId());
                packs.add(new GoodsReceiptService.FinishedPackLine(variant, input.qty()));
            }
            if (packs.isEmpty()) {
                throw ApiException.badRequest("Chưa chọn quy cách đóng gói");
            }
            return packs;
        }
        requireKgEquivalent(request.actualQty());
        ProductVariant variant = resolveFinishedVariant(order, request.variantId());
        BigDecimal trayKg = PackSizes.trayWeightKg(variant);
        if (trayKg.signum() <= 0) {
            throw ApiException.badRequest("Quy cách thành phẩm chưa có khối lượng khay hợp lệ");
        }
        BigDecimal physical = request.actualQty().divide(trayKg, 0, RoundingMode.UNNECESSARY);
        requireWholeTrays(physical);
        return List.of(new GoodsReceiptService.FinishedPackLine(variant, physical));
    }

    private List<GoodsReceiptService.FinishedPackLine> resolvePacksFromPlan(
            ProductionOrder order, ProductionOrderCompleteRequest request) {
        Map<Long, ProductVariant> allowed = new HashMap<>();
        for (ProductionOrderPlannedPack planned : order.getPlannedPacks()) {
            allowed.put(planned.getVariant().getId(), planned.getVariant());
        }
        List<FinishedPackInput> inputs = request.packs();
        if (inputs != null && !inputs.isEmpty()) {
            Set<Long> seen = new HashSet<>();
            List<GoodsReceiptService.FinishedPackLine> packs = new ArrayList<>();
            for (FinishedPackInput input : inputs) {
                if (input == null || input.qty() == null || input.qty().signum() <= 0) {
                    continue;
                }
                requireWholeTrays(input.qty());
                ProductVariant variant = allowed.get(input.variantId());
                if (variant == null) {
                    throw ApiException.badRequest(
                            "Quy cách đóng gói phải khớp khay đã khóa lúc kế hoạch");
                }
                if (!seen.add(input.variantId())) {
                    throw ApiException.badRequest("Mỗi quy cách chỉ được khai báo một lần khi đóng gói");
                }
                packs.add(new GoodsReceiptService.FinishedPackLine(variant, input.qty()));
            }
            if (packs.isEmpty()) {
                throw ApiException.badRequest("Chưa chọn quy cách đóng gói");
            }
            return packs;
        }
        if (allowed.size() == 1) {
            ProductVariant locked = allowed.values().iterator().next();
            requireKgEquivalent(request.actualQty());
            BigDecimal trayKg = PackSizes.trayWeightKg(locked);
            if (trayKg.signum() <= 0) {
                throw ApiException.badRequest("Quy cách thành phẩm chưa có khối lượng khay hợp lệ");
            }
            BigDecimal physical = request.actualQty().divide(trayKg, 0, RoundingMode.UNNECESSARY);
            requireWholeTrays(physical);
            return List.of(new GoodsReceiptService.FinishedPackLine(locked, physical));
        }
        throw ApiException.badRequest(
                "Lệnh đã khóa chia quy cách lúc kế hoạch — gửi packs khớp khay đã chọn");
    }

    private static boolean isPackLocked(ProductionOrder order) {
        return order.getSalesOrder() != null && order.getFinishedVariant() != null;
    }

    /**
     * Gắn / thay quy cách khay kế hoạch. Tổng (qty × trayKg) phải = plannedQty (quy đổi 1 kg).
     * Một pack → set finishedVariant; nhiều pack (chia) → finishedVariant = null.
     */
    private void applyPlannedPacks(
            ProductionOrder order,
            List<FinishedPackInput> packs,
            Long legacyVariantId,
            boolean allowEmpty) {
        List<FinishedPackInput> inputs =
                packs == null ? new ArrayList<>() : new ArrayList<>(packs);
        if (inputs.isEmpty() && legacyVariantId != null && order.getPlannedQty() != null) {
            ProductVariant legacy = resolveFinishedVariant(order, legacyVariantId);
            BigDecimal trayKg = PackSizes.trayWeightKg(legacy);
            if (trayKg.signum() <= 0) {
                throw ApiException.badRequest("Quy cách thành phẩm chưa có khối lượng khay hợp lệ");
            }
            BigDecimal physical = order.getPlannedQty().divide(trayKg, 0, RoundingMode.UNNECESSARY);
            inputs = List.of(new FinishedPackInput(legacyVariantId, physical));
        }
        if (inputs.isEmpty()) {
            if (allowEmpty) {
                return;
            }
            throw ApiException.badRequest(
                    "Chọn quy cách khay lúc kế hoạch (1 kg / 0,5 kg hoặc chia)");
        }
        Set<Long> seen = new HashSet<>();
        List<ProductionOrderPlannedPack> rows = new ArrayList<>();
        BigDecimal weightKg = BigDecimal.ZERO;
        for (FinishedPackInput input : inputs) {
            if (input == null || input.variantId() == null || input.qty() == null || input.qty().signum() <= 0) {
                continue;
            }
            requireWholeTrays(input.qty());
            if (!seen.add(input.variantId())) {
                throw ApiException.badRequest("Mỗi quy cách chỉ được khai báo một lần");
            }
            ProductVariant variant = resolveFinishedVariant(order, input.variantId());
            ProductionOrderPlannedPack row = new ProductionOrderPlannedPack();
            row.setVariant(variant);
            row.setQty(input.qty());
            rows.add(row);
            weightKg = weightKg.add(PackSizes.trayWeightKg(variant).multiply(input.qty()));
        }
        if (rows.isEmpty()) {
            throw ApiException.badRequest(
                    "Chọn quy cách khay lúc kế hoạch (1 kg / 0,5 kg hoặc chia)");
        }
        if (weightKg.compareTo(order.getPlannedQty()) != 0) {
            throw ApiException.badRequest(
                    "Tổng khối lượng quy cách ("
                            + weightKg.stripTrailingZeros().toPlainString()
                            + " kg quy đổi) phải bằng số lượng kế hoạch ("
                            + order.getPlannedQty().stripTrailingZeros().toPlainString()
                            + ")");
        }
        order.replacePlannedPacks(rows);
        if (rows.size() == 1) {
            order.setFinishedVariant(rows.get(0).getVariant());
        } else {
            order.setFinishedVariant(null);
        }
    }

    /** Lệnh từ đơn đặt trước: nếu chưa có planned pack thì suy từ finishedVariant + plannedQty. */
    private void ensurePlannedPacksForLockedOrder(ProductionOrder order) {
        if (order.hasPlannedPacks()) {
            return;
        }
        if (!isPackLocked(order)) {
            return;
        }
        ProductVariant locked = order.getFinishedVariant();
        BigDecimal trayKg = PackSizes.trayWeightKg(locked);
        if (trayKg.signum() <= 0 || order.getPlannedQty() == null) {
            return;
        }
        BigDecimal physical = order.getPlannedQty().divide(trayKg, 0, RoundingMode.HALF_UP);
        if (physical.signum() <= 0) {
            return;
        }
        ProductionOrderPlannedPack row = new ProductionOrderPlannedPack();
        row.setVariant(locked);
        row.setQty(physical);
        order.replacePlannedPacks(List.of(row));
    }

    /**
     * Dự tính tiền vật tư = NVL theo kg + VT đóng gói theo khay vật lý (khớp Giá vốn tạm bước 1).
     * Dòng material trên lệnh vẫn chỉ NVL kg — VT trừ thật lúc báo làm xong.
     */
    private void refreshEstimatedMaterialCost(
            ProductionOrder order, BomExplosionService.ExplosionResult weight) {
        if (weight == null) {
            return;
        }
        BigDecimal total = weight.estimatedMaterialCost() == null
                ? BigDecimal.ZERO
                : weight.estimatedMaterialCost();
        BigDecimal physical = plannedPhysicalTrays(order);
        if (physical != null && physical.signum() > 0) {
            BomExplosionService.ExplosionResult pack =
                    bomExplosionService.explodePackaging(order.getProduct().getId(), physical);
            if (pack != null && pack.estimatedMaterialCost() != null) {
                total = total.add(pack.estimatedMaterialCost());
            }
        }
        order.setEstimatedMaterialCost(total);
    }

    /** Ghi lại estimated NVL+VT khi lệnh đã có quy cách khay (lệnh cũ / preorder thiếu VT). */
    private void realignEstimatedMaterialCost(ProductionOrder order) {
        if (order == null
                || order.getStatus() == ProductionOrderStatus.CANCELLED
                || order.getProduct() == null
                || order.getPlannedQty() == null
                || order.getPlannedQty().signum() <= 0
                || !order.hasPlannedPacks()) {
            return;
        }
        try {
            BomExplosionService.ExplosionResult explosion =
                    bomExplosionService.explode(order.getProduct().getId(), order.getPlannedQty());
            if (explosion == null) {
                return;
            }
            refreshEstimatedMaterialCost(order, explosion);
        } catch (ApiException ignored) {
            // BOM/stock lỗi — giữ estimated cũ, không chặn xem lệnh.
        }
    }

    private void requirePackagingStock(ProductionOrder order) {
        BigDecimal physical = plannedPhysicalTrays(order);
        if (physical == null || physical.signum() <= 0) {
            throw ApiException.badRequest("Chưa khóa số khay vật lý để kiểm tra VT đóng gói");
        }
        BomExplosionService.ExplosionResult packaging =
                bomExplosionService.explodePackaging(order.getProduct().getId(), physical);
        boolean ok = packaging.lines().stream().allMatch(ProductionOrderMaterialLine::isSufficient);
        if (!ok) {
            throw ApiException.conflict(
                    "Không đủ vật tư đóng gói (xốp, màng…) để lưu / duyệt lệnh — nhập kho rồi thử lại");
        }
    }

    private static BigDecimal plannedPhysicalTrays(ProductionOrder order) {
        if (order.hasPlannedPacks()) {
            return order.getPlannedPacks().stream()
                    .map(ProductionOrderPlannedPack::getQty)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
        }
        return null;
    }

    /**
     * Ngày cần xong phải trước ngày hẹn khách (SalesRequest.expectedDate); hẹn đúng hôm nay thì cho chọn hôm nay.
     * Đã quá ngày hẹn khách thì chọn từ hôm nay trở đi. Chỉ bắt buộc với lệnh gắn đơn đặt trước.
     */
    private void validatePlannedDueForPreorder(ProductionOrder order, LocalDate plannedDueDate) {
        if (!isPackLocked(order)) {
            return;
        }
        LocalDate promised = PreorderDueDates.promisedDate(order.getSalesOrder());
        if (promised == null) {
            throw ApiException.badRequest(
                    "Yêu cầu khách chưa có Ngày dự kiến — cập nhật Khả năng đáp ứng trước khi lập kế hoạch");
        }
        if (plannedDueDate == null) {
            throw ApiException.badRequest("Nhập ngày cần hoàn thành (trước ngày hẹn giao cho khách)");
        }
        LocalDate today = LocalDate.now(clock.withZone(VN));
        if (promised.isBefore(today)) {
            if (plannedDueDate.isBefore(today)) {
                throw ApiException.badRequest(
                        "Đã quá ngày hẹn khách — chọn ngày cần hoàn thành từ hôm nay trở đi");
            }
            return;
        }
        // Không null: ngày hẹn chưa qua.
        if (plannedDueDate.isAfter(PreorderDueDates.suggest(promised, today))) {
            throw ApiException.badRequest(
                    promised.equals(today)
                            ? "Khách hẹn giao hôm nay — cần hoàn thành trong hôm nay"
                            : "Ngày cần hoàn thành phải trước ngày hẹn giao cho khách ("
                                    + promised.format(DateTimeFormatter.ofPattern("dd/MM/yyyy")) + ")");
        }
    }

    private static final int MAX_DEFECT_PROOF_IMAGES = 5;

    /**
     * Bổ sung ảnh minh chứng hỏng cho lệnh đã báo làm xong mà chưa có ảnh.
     * Đã có ảnh thì khóa, không thay được.
     */
    @Transactional
    public ProductionOrderResponse attachDefectProof(Long id, List<String> rawUrls, Long actorId) {
        ProductionOrder order = productionOrderRepository
                .findByIdForUpdate(id)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy lệnh sản xuất"));
        if (order.getStatus() != ProductionOrderStatus.AWAITING_RECEIPT
                && order.getStatus() != ProductionOrderStatus.COMPLETED) {
            throw ApiException.conflict("Chỉ đính kèm ảnh hỏng khi lệnh đã báo làm xong");
        }
        if (order.getDefectQty() == null || order.getDefectQty().signum() <= 0) {
            throw ApiException.badRequest("Lệnh không có khay hỏng — không cần ảnh minh chứng");
        }
        if (order.getDefectProofImageUrls() != null && !order.getDefectProofImageUrls().isEmpty()) {
            throw ApiException.conflict("Lệnh đã có ảnh minh chứng hỏng, không thay được");
        }
        List<String> proofs = normalizeDefectProofUrls(rawUrls);
        if (proofs.isEmpty()) {
            throw ApiException.badRequest("Vui lòng tải ít nhất một ảnh minh chứng khay hỏng");
        }
        order.setDefectProofImageUrls(new ArrayList<>(proofs));
        productionOrderRepository.save(order);
        Map<String, Object> detail = new HashMap<>();
        detail.put("code", order.getCode());
        detail.put("defectProofCount", proofs.size());
        auditLogService.record(actorId, "attach_defect_proof", REF_TYPE, order.getId(), detail);
        emitProduction(order.getId());
        return toResponse(requireOrder(id));
    }

    /** Chuẩn hoá URL ảnh minh chứng hỏng: bỏ trống, tối đa 5, chỉ https. */
    static List<String> normalizeDefectProofUrls(List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (String item : raw) {
            String url = Strings.trimToNull(item);
            if (url == null) {
                continue;
            }
            String lower = url.toLowerCase(Locale.ROOT);
            if (!lower.startsWith("https://")) {
                throw ApiException.badRequest("Ảnh minh chứng hỏng phải là đường dẫn https");
            }
            if (!out.contains(url)) {
                out.add(url);
            }
            if (out.size() > MAX_DEFECT_PROOF_IMAGES) {
                throw ApiException.badRequest("Tối đa " + MAX_DEFECT_PROOF_IMAGES + " ảnh minh chứng hỏng");
            }
        }
        return List.copyOf(out);
    }

    /**
     * Mỗi dòng leftover, trừ chi phí NVL thực tế: đồ khu lạnh → lô {@code <lô gốc>-TL} (trùng thì -TL2, -TL3…);
     * đồ khu khô → cộng lại vào lô đã xuất.
     * Source lot = dòng xuất sau cùng của NVL trên phiếu (khớp FE {@code lots[last]}).
     */
    private void applyLeftovers(
            ProductionOrder order,
            MaterialIssue issue,
            List<ProductionLeftoverInput> leftovers,
            AppUser actor,
            LocalDate today) {
        if (leftovers == null || leftovers.isEmpty()) {
            return;
        }
        List<MaterialIssueLine> issuedLines =
                materialIssueLineRepository.findByMaterialIssue_IdOrderBySortOrderAscIdAsc(issue.getId());
        Map<Long, IssuedMaterialAgg> byMaterial = aggregateIssued(issuedLines);

        Map<Long, BigDecimal> leftoverRequested = new HashMap<>();
        /** Số đã trả về theo từng dòng xuất (đồ khu khô) — nhiều dòng dư cùng NVL không trả quá số đã xuất. */
        Map<Long, BigDecimal> returnedByLine = new HashMap<>();
        List<ProductionLeftover> saved = new ArrayList<>();
        for (ProductionLeftoverInput input : leftovers) {
            if (input == null || input.qty() == null || input.qty().signum() <= 0) {
                continue;
            }
            IssuedMaterialAgg agg = requireLeftoverRoom(byMaterial, leftoverRequested, input);

            String note = "Trả lại NVL dư lệnh " + order.getCode();
            if (RawMaterialStockService.isColdStorage(agg.material)) {
                saved.add(leftoverToNewLot(order, agg, input, actor, today, note));
            } else {
                saved.addAll(leftoverToSourceLots(order, agg, input.qty(), returnedByLine, actor, note));
            }
        }
        if (!saved.isEmpty()) {
            leftoverRepository.saveAll(saved);
        }
    }

    /** Kiểm tra NVL dư như lúc ghi thật nhưng chưa đụng kho. */
    private void checkLeftovers(MaterialIssue issue, List<ProductionLeftoverInput> leftovers, LocalDate today) {
        if (leftovers == null || leftovers.isEmpty()) {
            return;
        }
        Map<Long, IssuedMaterialAgg> byMaterial = aggregateIssued(
                materialIssueLineRepository.findByMaterialIssue_IdOrderBySortOrderAscIdAsc(issue.getId()));
        Map<Long, BigDecimal> requested = new HashMap<>();
        for (ProductionLeftoverInput input : leftovers) {
            if (input == null || input.qty() == null || input.qty().signum() <= 0) {
                continue;
            }
            IssuedMaterialAgg agg = requireLeftoverRoom(byMaterial, requested, input);
            if (RawMaterialStockService.isColdStorage(agg.material)) {
                requireLeftoverExpiry(agg, input, today);
            }
        }
    }

    /** NVL dư phải có trên phiếu xuất và tổng dư không quá số đã xuất. */
    private static IssuedMaterialAgg requireLeftoverRoom(
            Map<Long, IssuedMaterialAgg> byMaterial, Map<Long, BigDecimal> requested, ProductionLeftoverInput input) {
        IssuedMaterialAgg agg = byMaterial.get(input.rawMaterialId());
        if (agg == null) {
            throw ApiException.badRequest("NVL dư không khớp phiếu xuất của lệnh");
        }
        BigDecimal total = requested.merge(input.rawMaterialId(), input.qty(), BigDecimal::add);
        if (total.compareTo(agg.totalIssued) > 0) {
            throw ApiException.badRequest(
                    "Số lượng dư " + agg.material.getName() + " vượt tổng đã xuất (" + agg.totalIssued + ")");
        }
        return agg;
    }

    private static void requireLeftoverExpiry(IssuedMaterialAgg agg, ProductionLeftoverInput input, LocalDate today) {
        if (input.expDate() == null) {
            throw ApiException.badRequest("Vui lòng nhập hạn dùng lô dư");
        }
        if (input.expDate().isBefore(today)) {
            throw ApiException.badRequest("Hạn dùng lô dư không được ở quá khứ");
        }
        if (agg.minExpDate != null && input.expDate().isAfter(agg.minExpDate)) {
            throw ApiException.badRequest(
                    "Hạn dùng lô dư không được muộn hơn hạn lô đã xuất (" + agg.minExpDate + ")");
        }
    }

    /**
     * Đồ khu lạnh (đã ra khỏi kho lạnh, có thể đã rã đông): tách lô {@code <lô gốc>-TL} (trùng → -TL2…), hạn do kho chọn,
     * không trước hôm nay và không muộn hơn hạn lô đã xuất; giá theo lô xuất sau cùng.
     */
    private ProductionLeftover leftoverToNewLot(
            ProductionOrder order, IssuedMaterialAgg agg, ProductionLeftoverInput input, AppUser actor, LocalDate today, String note) {
        requireLeftoverExpiry(agg, input, today);
        RawMaterialLot sourceLot = agg.lastLot;
        // Trả dư / nhập WAC cùng ĐG lúc xuất (WAC); lô -TL cũng ghi unitPrice = ĐG đó.
        BigDecimal lotPrice = sourceLot.getUnitPrice() == null ? BigDecimal.ZERO : sourceLot.getUnitPrice();
        BigDecimal creditPrice = costingService.resolveRawIssueUnitCost(agg.material.getId(), lotPrice);
        String lotCode = rawMaterialStockService.nextLeftoverLotCode(agg.material, sourceLot.getLotCode());
        RawMaterialLot returned = rawMaterialStockService.receive(
                agg.material, lotCode, null, input.expDate(), creditPrice, input.qty(), null, actor, note);
        return leftoverRow(order, agg.material, returned, input.qty(), input.expDate(), creditPrice);
    }

    /**
     * Đồ khu khô (khay, màng bọc, gia vị…): cộng lại vào chính lô đã xuất, giữ mã lô / HSD / đơn giá. Trả ngược từ dòng xuất
     * sau cùng, mỗi dòng không quá số đã xuất từ dòng đó → số và tiền từng lô luôn khớp.
     */
    private List<ProductionLeftover> leftoverToSourceLots(
            ProductionOrder order,
            IssuedMaterialAgg agg,
            BigDecimal qty,
            Map<Long, BigDecimal> returnedByLine,
            AppUser actor,
            String note) {
        List<ProductionLeftover> rows = new ArrayList<>();
        BigDecimal left = qty;
        for (int i = agg.lines.size() - 1; i >= 0 && left.signum() > 0; i--) {
            MaterialIssueLine line = agg.lines.get(i);
            BigDecimal room = line.getQtyIssued().subtract(returnedByLine.getOrDefault(line.getId(), BigDecimal.ZERO));
            BigDecimal back = left.min(room);
            if (back.signum() <= 0) {
                continue;
            }
            BigDecimal lotPrice =
                    line.getRawMaterialLot().getUnitPrice() == null
                            ? BigDecimal.ZERO
                            : line.getRawMaterialLot().getUnitPrice();
            BigDecimal creditPrice = costingService.resolveRawIssueUnitCost(agg.material.getId(), lotPrice);
            RawMaterialLot lot = rawMaterialStockService.returnToLot(
                    line.getRawMaterialLot().getId(),
                    back,
                    creditPrice,
                    RawMaterialStockService.REF_PRODUCTION_ORDER,
                    order.getId(),
                    actor,
                    note);
            returnedByLine.merge(line.getId(), back, BigDecimal::add);
            rows.add(leftoverRow(order, agg.material, lot, back, lot.getExpDate(), creditPrice));
            left = left.subtract(back);
        }
        return rows;
    }

    /** Một dòng NVL dư + trừ tiền phần dư khỏi chi phí NVL thực tế của lệnh. */
    private static ProductionLeftover leftoverRow(
            ProductionOrder order, RawMaterial material, RawMaterialLot lot, BigDecimal qty, LocalDate expDate, BigDecimal unitPrice) {
        BigDecimal amount = qty.multiply(unitPrice).setScale(2, RoundingMode.HALF_UP);
        BigDecimal cost = order.getActualMaterialCost() == null ? BigDecimal.ZERO : order.getActualMaterialCost();
        BigDecimal credited = cost.subtract(amount);
        order.setActualMaterialCost(credited.signum() < 0 ? BigDecimal.ZERO : credited);

        ProductionLeftover row = new ProductionLeftover();
        row.setProductionOrder(order);
        row.setRawMaterial(material);
        row.setLot(lot);
        row.setQty(qty);
        row.setExpDate(expDate);
        row.setAmount(amount);
        return row;
    }

    private static Map<Long, IssuedMaterialAgg> aggregateIssued(List<MaterialIssueLine> lines) {
        Map<Long, IssuedMaterialAgg> map = new HashMap<>();
        for (MaterialIssueLine line : lines) {
            if (line.getRawMaterialLot() == null
                    || line.getQtyIssued() == null
                    || line.getQtyIssued().signum() <= 0) {
                continue;
            }
            Long materialId = line.getRawMaterial().getId();
            IssuedMaterialAgg agg = map.computeIfAbsent(
                    materialId, id -> new IssuedMaterialAgg(line.getRawMaterial()));
            agg.totalIssued = agg.totalIssued.add(line.getQtyIssued());
            agg.lastLot = line.getRawMaterialLot();
            agg.lines.add(line);
            LocalDate exp = line.getRawMaterialLot().getExpDate();
            if (exp != null) {
                agg.minExpDate = agg.minExpDate == null || exp.isBefore(agg.minExpDate) ? exp : agg.minExpDate;
            }
        }
        return map;
    }

    /** VT đóng gói cần cho số khay vật lý; thiếu tồn thì báo lỗi. */
    private List<ProductionOrderMaterialLine> requirePackagingLines(ProductionOrder order, BigDecimal physicalTrays) {
        BomExplosionService.ExplosionResult pack =
                bomExplosionService.explodePackaging(order.getProduct().getId(), physicalTrays);
        for (ProductionOrderMaterialLine mol : pack.lines()) {
            if (!mol.isSufficient()) {
                throw ApiException.conflict(
                        "Không đủ vật tư đóng gói "
                                + mol.getRawMaterial().getName()
                                + " (cần "
                                + mol.getRequiredQty().stripTrailingZeros().toPlainString()
                                + " cho "
                                + physicalTrays.stripTrailingZeros().toPlainString()
                                + " khay vật lý — còn dùng được "
                                + mol.getOnHandQty().stripTrailingZeros().toPlainString()
                                + ")");
            }
        }
        return pack.lines();
    }

    /**
     * Trừ VT đóng gói (khay xốp, màng…) theo số khay vật lý lúc đóng gói; cộng vào chi phí NVL thực tế.
     */
    private void issuePackagingMaterials(
            ProductionOrder order, MaterialIssue issue, BigDecimal physicalTrays, AppUser actor) {
        if (physicalTrays == null || physicalTrays.signum() <= 0) {
            return;
        }
        List<ProductionOrderMaterialLine> packLines = requirePackagingLines(order, physicalTrays);
        if (packLines.isEmpty()) {
            return;
        }
        Long refId = issue != null ? issue.getId() : order.getId();
        String note = "VT đóng gói lệnh "
                + order.getCode()
                + " · "
                + physicalTrays.stripTrailingZeros().toPlainString()
                + " khay";
        BigDecimal packCost = BigDecimal.ZERO;
        int sort = 0;
        if (issue != null) {
            List<MaterialIssueLine> existing =
                    materialIssueLineRepository.findByMaterialIssue_IdOrderBySortOrderAscIdAsc(issue.getId());
            if (!existing.isEmpty()) {
                sort = existing.get(existing.size() - 1).getSortOrder() + 1;
            }
        }
        for (ProductionOrderMaterialLine mol : packLines) {
            List<RawMaterialStockService.IssueSlice> slices = rawMaterialStockService.issueFefo(
                    mol.getRawMaterial(),
                    mol.getRequiredQty(),
                    RawMaterialStockService.REF_MATERIAL_ISSUE,
                    refId,
                    actor,
                    note);
            boolean first = true;
            for (RawMaterialStockService.IssueSlice slice : slices) {
                BigDecimal unit = slice.unitCost() == null ? BigDecimal.ZERO : slice.unitCost();
                packCost = packCost.add(unit.multiply(slice.qty()).setScale(2, RoundingMode.HALF_UP));
                if (issue != null) {
                    MaterialIssueLine line = new MaterialIssueLine();
                    line.setMaterialIssue(issue);
                    line.setRawMaterial(mol.getRawMaterial());
                    line.setQtyRequired(first ? mol.getRequiredQty() : BigDecimal.ZERO);
                    line.setQtyIssued(slice.qty());
                    line.setRawMaterialLot(slice.lot());
                    line.setSortOrder(sort++);
                    materialIssueLineRepository.save(line);
                    first = false;
                }
            }
        }
        BigDecimal current =
                order.getActualMaterialCost() == null ? BigDecimal.ZERO : order.getActualMaterialCost();
        order.setActualMaterialCost(
                current.add(packCost).setScale(2, RoundingMode.HALF_UP));
    }

    /**
     * Báo làm xong: chọn quy cách khi đóng gói; không chọn thì khay 1 kg (hoặc quy cách đầu đang bán).
     */
    private ProductVariant resolveFinishedVariant(ProductionOrder order, Long variantId) {
        Long productId = order.getProduct().getId();
        if (variantId != null) {
            return requireVariantOf(productId, variantId);
        }
        ProductVariant planned = order.getFinishedVariant();
        if (planned != null && planned.isActive()) {
            return planned;
        }
        return defaultVariant(productId)
                .orElseThrow(() -> ApiException.conflict(
                        "Sản phẩm chưa có quy cách đang bán — chọn variantId khi báo hoàn thành"));
    }

    private ProductVariant requireVariantOf(Long productId, Long variantId) {
        ProductVariant variant = productVariantRepository
                .findById(variantId)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy quy cách sản phẩm"));
        if (!variant.getProduct().getId().equals(productId)) {
            throw ApiException.badRequest("Quy cách không thuộc sản phẩm của lệnh");
        }
        if (!variant.isActive()) {
            throw ApiException.conflict("Quy cách đã ngừng bán");
        }
        return variant;
    }

    /** Không chọn loại khay → ưu tiên khay 1 kg, không có thì quy cách đầu tiên đang bán. */
    private Optional<ProductVariant> defaultVariant(Long productId) {
        List<ProductVariant> active = productVariantRepository.findByProduct_IdOrderByIdAsc(productId).stream()
                .filter(ProductVariant::isActive)
                .toList();
        return active.stream()
                .filter(PackSizes::isOneKg)
                .findFirst()
                .or(() -> active.stream().findFirst());
    }

    private ProductionOrder requireOrder(Long id) {
        return productionOrderRepository
                .findWithHeaderById(id)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy lệnh sản xuất"));
    }

    /** Kho lưu nháp → Chủ nhận thông báo chờ duyệt. */
    private void notifyDraftAwaitingApproval(ProductionOrder order, AppUser actor, boolean updated) {
        if (ownerNotifier == null || order == null || order.getId() == null) {
            return;
        }
        String who = displayName(actor, "Nhân viên kho");
        String product = order.getProduct() == null ? "" : order.getProduct().getName();
        String qty = formatQty(order.getPlannedQty());
        String title = updated ? "Lệnh SX đã cập nhật nháp" : "Lệnh SX chờ duyệt";
        String action = updated ? "đã cập nhật nháp" : "đã lưu nháp";
        String body = who + " " + action + " " + order.getCode()
                + (product.isBlank() ? "" : " · " + product)
                + (qty.isBlank() ? "" : " · " + qty + " khay");
        ownerNotifier.notifyOwners("production-draft", title, body, productionLink(order.getId()));
    }

    /** Chủ duyệt → Kho nhận thông báo để tiếp tục xuất NVL / sản xuất. */
    private void notifyProductionApproved(ProductionOrder order, AppUser actor) {
        if (order == null || order.getId() == null) {
            return;
        }
        String who = displayName(actor, "Chủ");
        String product = order.getProduct() == null ? "" : order.getProduct().getName();
        String qty = formatQty(order.getPlannedQty());
        String body = who + " đã duyệt " + order.getCode()
                + (product.isBlank() ? "" : " · " + product)
                + (qty.isBlank() ? "" : " · " + qty + " khay")
                + " — có thể xuất NVL";
        String link = productionLink(order.getId());
        notifyWarehouseStaff("production-approved", "Lệnh SX đã được duyệt", body, link);
        notifyCreatorExcludingActor(
                order.getCreatedBy(),
                actor,
                "production-approved",
                "Lệnh SX đã được duyệt",
                body,
                link,
                true,
                false);
    }

    /**
     * Hủy/từ chối lệnh: Chủ hủy → báo kho; kho hủy nháp → báo Chủ.
     * Luôn báo người tạo (nếu khác người hủy và chưa nhận qua role broadcast).
     */
    private void notifyProductionCancelled(
            ProductionOrder order, AppUser actor, ProductionOrderStatus previous) {
        if (order == null || order.getId() == null) {
            return;
        }
        String who = displayName(actor, "Người dùng");
        String product = order.getProduct() == null ? "" : order.getProduct().getName();
        boolean wasDraft = previous == ProductionOrderStatus.DRAFT;
        String title = wasDraft ? "Lệnh SX đã bị từ chối/hủy" : "Lệnh SX đã bị hủy";
        String body = who + " đã hủy " + order.getCode()
                + (product.isBlank() ? "" : " · " + product)
                + (wasDraft ? " (bản nháp)" : "")
                + ". Lý do: " + order.getCancelReason();
        String link = productionLink(order.getId());
        boolean warehouseNotified = false;
        boolean ownersNotified = false;
        if (isOwnerOrAdmin(actor)) {
            notifyWarehouseStaff("production-cancelled", title, body, link);
            warehouseNotified = true;
        } else if (ownerNotifier != null) {
            ownerNotifier.notifyOwners("production-cancelled", title, body, link);
            ownersNotified = true;
        }
        notifyCreatorExcludingActor(
                order.getCreatedBy(),
                actor,
                "production-cancelled",
                title,
                body,
                link,
                warehouseNotified,
                ownersNotified);
    }

    private void notifyWarehouseStaff(String type, String title, String body, String link) {
        if (staffNotifier == null) {
            return;
        }
        staffNotifier.notifyRoles(List.of(DefaultRoles.WAREHOUSE), type, title, body, link);
    }

    private void notifyCreatorExcludingActor(
            AppUser creator,
            AppUser actor,
            String type,
            String title,
            String body,
            String link,
            boolean warehouseAlreadyNotified,
            boolean ownersAlreadyNotified) {
        if (notificationService == null || creator == null || creator.getId() == null) {
            return;
        }
        if (actor != null && actor.getId() != null && actor.getId().equals(creator.getId())) {
            return;
        }
        String role = creator.getRole() == null ? null : creator.getRole().getCode();
        if (warehouseAlreadyNotified && DefaultRoles.WAREHOUSE.equals(role)) {
            return;
        }
        if (ownersAlreadyNotified && DefaultRoles.OWNER.equals(role)) {
            return;
        }
        notificationService.notifyUser(creator, type, title, body, link);
    }

    private static boolean isOwnerOrAdmin(AppUser user) {
        if (user == null || user.getRole() == null || user.getRole().getCode() == null) {
            return false;
        }
        String code = user.getRole().getCode();
        return DefaultRoles.OWNER.equals(code) || DefaultRoles.ADMIN.equals(code);
    }

    private static String displayName(AppUser user, String fallback) {
        if (user == null || user.getFullName() == null || user.getFullName().isBlank()) {
            return fallback;
        }
        return user.getFullName().trim();
    }

    private static String formatQty(BigDecimal qty) {
        if (qty == null) {
            return "";
        }
        return qty.stripTrailingZeros().toPlainString();
    }

    private static String productionLink(Long id) {
        return "/production-orders/" + id;
    }

    private ProductionOrderResponse toResponse(ProductionOrder order) {
        List<ProductionOrderMaterialLine> lines = order.getMaterialLines();
        if (lines == null || lines.isEmpty()) {
            lines = materialLineRepository.findByProductionOrder_IdOrderBySortOrderAscIdAsc(order.getId());
        }
        if (order.getStatus() == ProductionOrderStatus.DRAFT) {
            bomExplosionService.refreshAvailability(lines);
        }
        List<ProductionOrderMaterialLineResponse> materials =
                lines.stream().map(ProductionOrderMaterialLineResponse::from).toList();
        List<ProductionLeftoverResponse> leftovers = leftoverRepository
                .findByProductionOrder_IdOrderByIdAsc(order.getId())
                .stream()
                .map(ProductionLeftoverResponse::from)
                .toList();
        List<ProductionOrderPlannedPack> packRows = order.getPlannedPacks();
        if (packRows == null || packRows.isEmpty()) {
            packRows = plannedPackRepository.findByProductionOrder_IdOrderBySortOrderAscIdAsc(order.getId());
        }
        List<PlannedPackResponse> plannedPacks =
                packRows.stream().map(PlannedPackResponse::from).toList();
        BigDecimal unitCost = null;
        Integer markupPercent = null;
        BigDecimal suggestedSellPrice = null;
        List<TrayPriceResponse> trayPrices = List.of();
        FinishedPutAwayResponse putAway = null;
        if (order.getStatus() == ProductionOrderStatus.COMPLETED) {
            GoodsReceipt finished = order.getFinishedReceipt();
            putAway = finished == null ? null : goodsReceiptService.finishedPutAway(finished.getId());
            BigDecimal material =
                    order.getActualMaterialCost() == null ? BigDecimal.ZERO : order.getActualMaterialCost();
            // unitCost lệnh = vốn / kg. Ưu tiên kg thực nhập kho (khớp giá lô) — kho có thể nhập ít hơn số báo đạt.
            BigDecimal qtyKg = putAway != null && putAway.receivedKg() != null && putAway.receivedKg().signum() > 0
                    ? putAway.receivedKg()
                    : order.getActualQty();
            if (qtyKg != null && qtyKg.signum() > 0) {
                unitCost = material.divide(qtyKg, 2, RoundingMode.HALF_UP);
                markupPercent = appConfigService.sellPriceMarkupPercent();
                suggestedSellPrice = appConfigService.sellPriceFromUnitCost(unitCost);
                trayPrices = trayPrices(order, suggestedSellPrice);
            }
        }
        LocalDate suggestedDueDate = order.getStatus() == ProductionOrderStatus.DRAFT && isPackLocked(order)
                ? PreorderDueDates.suggest(
                        PreorderDueDates.promisedDate(order.getSalesOrder()), LocalDate.now(clock.withZone(VN)))
                : null;
        return ProductionOrderResponse.from(
                order,
                materials,
                leftovers,
                unitCost,
                markupPercent,
                suggestedSellPrice,
                null,
                putAway,
                trayPrices,
                plannedPacks,
                suggestedDueDate);
    }

    /**
     * Giá đang bán và giá gợi ý của từng khay (khay 1 kg trước). Khay ngừng bán chỉ hiện khi là khay vừa làm.
     */
    private List<TrayPriceResponse> trayPrices(ProductionOrder order, BigDecimal priceOneKg) {
        ProductVariant produced = order.getFinishedVariant();
        Long producedId = produced == null ? null : produced.getId();
        List<ProductVariant> shown = productVariantRepository
                .findByProduct_IdOrderByIdAsc(order.getProduct().getId())
                .stream()
                .filter(v -> v.isActive() || v.getId().equals(producedId))
                .toList();
        List<ProductVariant> sorted = new ArrayList<>(shown.stream().filter(PackSizes::isOneKg).toList());
        shown.stream().filter(v -> !PackSizes.isOneKg(v)).forEach(sorted::add);
        return sorted.stream()
                .map(v -> new TrayPriceResponse(
                        v.getId(),
                        v.getSku(),
                        v.getPackLabel(),
                        v.getUnitWeightG(),
                        v.isActive(),
                        v.getId().equals(producedId),
                        v.getListPrice(),
                        PackSizes.trayPrice(priceOneKg, v)))
                .toList();
    }

    /** Số khay vật lý — nguyên, > 0. */
    private static void requireWholeTrays(BigDecimal qty) {
        if (qty == null || qty.signum() <= 0 || qty.stripTrailingZeros().scale() > 0) {
            throw ApiException.badRequest("Số lượng phải là số khay nguyên lớn hơn 0");
        }
    }

    /**
     * Kg quy đổi 1 kg ({@code plannedQty} / {@code actualQty} / defect theo kg): > 0 và bội 0,5
     * (vd. 5 khay 0,5 kg → 2,5).
     */
    private static void requireKgEquivalent(BigDecimal qty) {
        if (qty == null || qty.signum() <= 0) {
            throw ApiException.badRequest("Số lượng phải lớn hơn 0");
        }
        BigDecimal doubled = qty.multiply(new BigDecimal("2"));
        if (doubled.stripTrailingZeros().scale() > 0) {
            throw ApiException.badRequest(
                    "Số lượng quy đổi 1 kg phải là bội số của 0,5 (vd. 1; 1,5; 2)");
        }
    }

    private static String blankToNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }

    private static final class IssuedMaterialAgg {
        private final RawMaterial material;
        private BigDecimal totalIssued = BigDecimal.ZERO;
        private RawMaterialLot lastLot;
        private LocalDate minExpDate;
        /** Các dòng xuất của NVL theo thứ tự xuất (đồ khu khô trả ngược từ dòng cuối). */
        private final List<MaterialIssueLine> lines = new ArrayList<>();

        private IssuedMaterialAgg(RawMaterial material) {
            this.material = material;
        }
    }
}
