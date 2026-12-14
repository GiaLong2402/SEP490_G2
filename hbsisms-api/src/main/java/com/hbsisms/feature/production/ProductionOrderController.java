package com.hbsisms.feature.production;

import com.hbsisms.common.web.PageRequests;
import com.hbsisms.common.web.PageResponse;
import com.hbsisms.feature.production.dto.DefectProofRequest;
import com.hbsisms.feature.production.dto.DefectReviewRequest;
import com.hbsisms.feature.production.dto.ProductionBomProductResponse;
import com.hbsisms.feature.production.dto.ProductionMaterialPreviewResponse;
import com.hbsisms.feature.production.dto.ProductionOrderCancelRequest;
import com.hbsisms.feature.production.dto.ProductionOrderCompleteRequest;
import com.hbsisms.feature.production.dto.ProductionOrderCreateRequest;
import com.hbsisms.feature.production.dto.ProductionOrderResponse;
import com.hbsisms.feature.production.dto.ProductionOrderUpdateRequest;
import com.hbsisms.security.AuthUser;
import jakarta.validation.Valid;
import java.math.BigDecimal;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/production-orders")
@PreAuthorize("hasAuthority('inventory')")
public class ProductionOrderController {

    private final ProductionOrderService productionOrderService;
    private final ProductionPlanningService productionPlanningService;

    public ProductionOrderController(
            ProductionOrderService productionOrderService,
            ProductionPlanningService productionPlanningService) {
        this.productionOrderService = productionOrderService;
        this.productionPlanningService = productionPlanningService;
    }

    @GetMapping
    public PageResponse<ProductionOrderResponse> list(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String status,
            /** true = chỉ lệnh nháp chờ Chủ duyệt, bỏ qua status. */
            @RequestParam(defaultValue = "false") boolean awaitingApproval,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "" + PageRequests.DEFAULT_PAGE_SIZE) int pageSize) {
        if (awaitingApproval) {
            return productionOrderService.listAwaitingApproval(q, page, pageSize);
        }
        return productionOrderService.list(q, status, page, pageSize);
    }

    /** Inter1 #48 note: list SP đã có BOM — quyền inventory (không cần products). */
    @GetMapping("/bom-products")
    public List<ProductionBomProductResponse> bomProducts() {
        return productionPlanningService.listBomProducts();
    }

    /** Inter1 #48 note: xem trước NVL cần dùng + tồn dùng được (bỏ lô hết hạn). */
    @GetMapping("/material-preview")
    public ProductionMaterialPreviewResponse materialPreview(
            @RequestParam Long productId,
            @RequestParam BigDecimal plannedQty,
            @RequestParam(required = false) Long variantId) {
        return productionPlanningService.previewMaterials(productId, plannedQty, variantId);
    }

    /** VT đóng gói theo số khay vật lý (xốp, túi…) — xem trước lúc báo hoàn thành. */
    @GetMapping("/packaging-preview")
    public ProductionMaterialPreviewResponse packagingPreview(
            @RequestParam Long productId, @RequestParam BigDecimal physicalTrayCount) {
        return productionPlanningService.previewPackaging(productId, physicalTrayCount);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ProductionOrderResponse create(
            @Valid @RequestBody ProductionOrderCreateRequest request,
            @AuthenticationPrincipal AuthUser actor) {
        return productionOrderService.create(request, actor == null ? null : actor.id());
    }

    @GetMapping("/{id}")
    public ProductionOrderResponse get(@PathVariable Long id) {
        return productionOrderService.get(id);
    }

    @PutMapping("/{id}")
    public ProductionOrderResponse update(
            @PathVariable Long id,
            @Valid @RequestBody ProductionOrderUpdateRequest request,
            @AuthenticationPrincipal AuthUser actor) {
        return productionOrderService.update(id, request, actor == null ? null : actor.id());
    }

    /** Sơ đồ Inter: duyệt lệnh / xuất NVL — admin hoặc owner. */
    @PostMapping("/{id}/approve")
    @PreAuthorize("hasAuthority('inventory') and @roles.ownerOrAdmin()")
    public ProductionOrderResponse approve(
            @PathVariable Long id, @AuthenticationPrincipal AuthUser actor) {
        return productionOrderService.approve(id, actor == null ? null : actor.id());
    }

    @PostMapping("/{id}/cancel")
    public ProductionOrderResponse cancel(
            @PathVariable Long id,
            @Valid @RequestBody ProductionOrderCancelRequest request,
            @AuthenticationPrincipal AuthUser actor) {
        return productionOrderService.cancel(id, request.reason(), actor == null ? null : actor.id());
    }

    /** Báo hoàn thành (đạt/hỏng + ảnh nếu có) → phiếu nhập TP; không chờ duyệt hỏng. */
    @PostMapping("/{id}/complete")
    @PreAuthorize("hasAuthority('inventory') and @roles.warehouseOps()")
    public ProductionOrderResponse complete(
            @PathVariable Long id,
            @Valid @RequestBody ProductionOrderCompleteRequest request,
            @AuthenticationPrincipal AuthUser actor) {
        return productionOrderService.complete(id, request, actor == null ? null : actor.id());
    }

    /** Legacy: duyệt / từ chối hàng hỏng còn PENDING (lệnh cũ). Luồng mới không tạo PENDING. */
    @PostMapping("/{id}/defect-review")
    @PreAuthorize("hasAuthority('inventory') and @roles.ownerOrAdmin()")
    public ProductionOrderResponse reviewDefect(
            @PathVariable Long id,
            @Valid @RequestBody DefectReviewRequest request,
            @AuthenticationPrincipal AuthUser actor) {
        return productionOrderService.reviewDefect(
                id, request.approved(), request.note(), actor == null ? null : actor.id());
    }

    /** Bổ sung ảnh minh chứng khay hỏng khi lệnh cũ chưa có ảnh (không thay ảnh đã có). */
    @PatchMapping("/{id}/defect-proof")
    @PreAuthorize("hasAuthority('inventory') and @roles.warehouseOps()")
    public ProductionOrderResponse attachDefectProof(
            @PathVariable Long id,
            @Valid @RequestBody DefectProofRequest request,
            @AuthenticationPrincipal AuthUser actor) {
        return productionOrderService.attachDefectProof(
                id, request.defectProofImageUrls(), actor == null ? null : actor.id());
    }
}
