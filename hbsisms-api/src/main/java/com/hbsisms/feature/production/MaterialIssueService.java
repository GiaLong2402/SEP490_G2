package com.hbsisms.feature.production;

import com.hbsisms.common.exception.ApiException;
import com.hbsisms.common.text.Strings;
import com.hbsisms.feature.inventory.RawMaterial;
import com.hbsisms.feature.inventory.RawMaterialRepository;
import com.hbsisms.feature.inventory.RawQuantityRules;
import com.hbsisms.feature.inventory.RawMaterialStockService;
import com.hbsisms.feature.inventory.RawMaterialStockService.IssueSlice;
import com.hbsisms.feature.production.dto.MaterialIssueConfirmRequest;
import com.hbsisms.feature.production.dto.MaterialIssueLineResponse;
import com.hbsisms.feature.production.dto.MaterialIssueResponse;
import com.hbsisms.feature.realtime.RealtimeEventService;
import com.hbsisms.feature.system.BusinessCodeService;
import com.hbsisms.feature.user.AppUser;
import com.hbsisms.feature.user.UserRepository;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class MaterialIssueService {

    private final MaterialIssueRepository materialIssueRepository;
    private final MaterialIssueLineRepository materialIssueLineRepository;
    private final ProductionOrderRepository productionOrderRepository;
    private final RawMaterialRepository rawMaterialRepository;
    private final RawMaterialStockService rawMaterialStockService;
    private final BusinessCodeService businessCodeService;
    private final UserRepository userRepository;
    private final Clock clock;
    private RealtimeEventService realtimeEvents;

    @Autowired
    void setRealtimeEventService(RealtimeEventService realtimeEvents) {
        this.realtimeEvents = realtimeEvents;
    }

    public MaterialIssueService(
            MaterialIssueRepository materialIssueRepository,
            MaterialIssueLineRepository materialIssueLineRepository,
            ProductionOrderRepository productionOrderRepository,
            RawMaterialRepository rawMaterialRepository,
            RawMaterialStockService rawMaterialStockService,
            BusinessCodeService businessCodeService,
            UserRepository userRepository,
            Clock clock) {
        this.materialIssueRepository = materialIssueRepository;
        this.materialIssueLineRepository = materialIssueLineRepository;
        this.productionOrderRepository = productionOrderRepository;
        this.rawMaterialRepository = rawMaterialRepository;
        this.rawMaterialStockService = rawMaterialStockService;
        this.businessCodeService = businessCodeService;
        this.userRepository = userRepository;
        this.clock = clock;
    }

    public MaterialIssueResponse get(Long id) {
        MaterialIssue issue = materialIssueRepository
                .findWithHeaderById(id)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy phiếu xuất NVL"));
        return toResponse(issue);
    }

    /**
     * Task 49: tạo phiếu xuất PENDING từ lệnh đã duyệt — chưa trừ tồn (task 50).
     */
    @Transactional
    public MaterialIssue createPendingFromOrder(ProductionOrder order, Long actorId) {
        materialIssueRepository.findByProductionOrder_Id(order.getId()).ifPresent(existing -> {
            throw ApiException.conflict("Lệnh sản xuất đã có phiếu xuất NVL: " + existing.getCode());
        });

        AppUser actor = actorId == null ? null : userRepository.findById(actorId).orElse(null);
        MaterialIssue issue = new MaterialIssue();
        issue.setCode(businessCodeService.nextMaterialIssueCode());
        issue.setProductionOrder(order);
        issue.setStatus(MaterialIssueStatus.PENDING);
        issue.setCreatedBy(actor);

        List<MaterialIssueLine> lines = new ArrayList<>();
        for (ProductionOrderMaterialLine mol : order.getMaterialLines()) {
            MaterialIssueLine line = new MaterialIssueLine();
            line.setRawMaterial(mol.getRawMaterial());
            BigDecimal need = mol.getRequiredQty();
            if (mol.getRawMaterial() != null
                    && RawQuantityRules.isPieceUnit(mol.getRawMaterial().getUnit())) {
                need = RawQuantityRules.wholeRequired(need);
            }
            line.setQtyRequired(need);
            lines.add(line);
        }
        if (lines.isEmpty()) {
            throw ApiException.badRequest("Lệnh sản xuất không có dòng nguyên liệu");
        }
        issue.replaceLines(lines);
        MaterialIssue saved = materialIssueRepository.save(issue);
        order.setMaterialIssue(saved);
        return saved;
    }

    /**
     * Task 50: xác nhận xuất NVL — luôn FEFO (bỏ lô hết hạn), trừ tồn, lệnh → IN_PROGRESS.
     * Đã COMPLETED → trả response, không trừ thêm.
     */
    @Transactional
    public MaterialIssueResponse confirm(Long id, MaterialIssueConfirmRequest request, Long actorId) {
        MaterialIssue locked = materialIssueRepository
                .findByIdForUpdate(id)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy phiếu xuất NVL"));

        if (locked.getStatus() == MaterialIssueStatus.COMPLETED) {
            healOrderInProgressIfStuck(locked);
            return toResponse(materialIssueRepository
                    .findWithHeaderById(id)
                    .orElse(locked));
        }
        if (locked.getStatus() == MaterialIssueStatus.CANCELLED) {
            throw ApiException.conflict("Phiếu xuất NVL đã hủy");
        }
        if (locked.getStatus() != MaterialIssueStatus.PENDING) {
            throw ApiException.conflict("Không thể xác nhận phiếu xuất ở trạng thái hiện tại");
        }

        ProductionOrder order = productionOrderRepository
                .findByIdForUpdate(locked.getProductionOrder().getId())
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy lệnh sản xuất"));
        if (order.getStatus() != ProductionOrderStatus.APPROVED) {
            throw ApiException.conflict("Chỉ xuất NVL khi lệnh đang ở trạng thái Đã duyệt");
        }

        List<MaterialIssueLine> requiredLines = materialIssueLineRepository
                .findByMaterialIssue_IdOrderBySortOrderAscIdAsc(locked.getId());
        if (requiredLines.isEmpty()) {
            throw ApiException.badRequest("Phiếu xuất không có dòng nguyên liệu");
        }

        Map<Long, BigDecimal> requiredByMaterial = new LinkedHashMap<>();
        for (MaterialIssueLine line : requiredLines) {
            RawMaterial raw = line.getRawMaterial();
            BigDecimal need = line.getQtyRequired() == null ? BigDecimal.ZERO : line.getQtyRequired();
            // Phiếu/lệnh cũ: VT đếm cái còn 1,01 do % hao BOM — chuẩn hóa số nguyên trước FEFO.
            if (raw != null && RawQuantityRules.isPieceUnit(raw.getUnit())) {
                need = RawQuantityRules.wholeRequired(need);
            }
            if (need.signum() <= 0) {
                continue;
            }
            requiredByMaterial.merge(raw.getId(), need, BigDecimal::add);
        }
        if (requiredByMaterial.isEmpty()) {
            throw ApiException.badRequest("Phiếu xuất không có số lượng nguyên liệu cần xuất");
        }

        AppUser actor = actorId == null ? null : userRepository.findById(actorId).orElse(null);
        String userNote = request == null ? null : Strings.trimToNull(request.note());
        String ledgerNote = userNote != null
                ? userNote
                : "Xuất NVL phiếu " + locked.getCode() + " / lệnh " + order.getCode();

        List<MaterialIssueLine> issuedLines = new ArrayList<>();
        BigDecimal totalCost = BigDecimal.ZERO;
        int sort = 0;

        List<Long> materialIds = requiredByMaterial.keySet().stream().sorted().toList();
        Map<Long, RawMaterial> lockedMaterials = new LinkedHashMap<>();
        for (Long materialId : materialIds) {
            RawMaterial material = rawMaterialRepository
                    .findByIdForUpdate(materialId)
                    .orElseThrow(() -> ApiException.notFound("Không tìm thấy nguyên liệu"));
            lockedMaterials.put(materialId, material);
            BigDecimal merged = requiredByMaterial.get(materialId);
            if (RawQuantityRules.isPieceUnit(material.getUnit())) {
                requiredByMaterial.put(materialId, RawQuantityRules.wholeRequired(merged));
            }
        }

        for (Map.Entry<Long, BigDecimal> entry : requiredByMaterial.entrySet()) {
            RawMaterial material = lockedMaterials.get(entry.getKey());
            List<IssueSlice> slices = rawMaterialStockService.issueFefo(
                    material,
                    entry.getValue(),
                    RawMaterialStockService.REF_MATERIAL_ISSUE,
                    locked.getId(),
                    actor,
                    ledgerNote);
            boolean first = true;
            for (IssueSlice slice : slices) {
                BigDecimal qtyRequiredOnLine = first ? entry.getValue() : BigDecimal.ZERO;
                first = false;
                issuedLines.add(toIssuedLine(material, qtyRequiredOnLine, slice, sort++));
                totalCost = totalCost.add(costOf(slice));
            }
        }

        locked.replaceLines(issuedLines);
        locked.setNote(userNote);
        locked.setStatus(MaterialIssueStatus.COMPLETED);
        locked.setCompletedAt(Instant.now(clock));
        locked.setCompletedBy(actor);
        materialIssueRepository.saveAndFlush(locked);

        BigDecimal actualCost = totalCost.setScale(2, RoundingMode.HALF_UP);
        // JPQL — entity save dễ không ghi status khi OneToOne MaterialIssue đang khóa cùng lệnh.
        int advanced = productionOrderRepository.markInProgressAfterMaterialIssue(order.getId(), actualCost);
        if (advanced == 0) {
            throw ApiException.conflict("Không cập nhật được lệnh sang Đang sản xuất — thử lại");
        }
        order.setStatus(ProductionOrderStatus.IN_PROGRESS);
        order.setActualMaterialCost(actualCost);
        if (realtimeEvents != null) {
            realtimeEvents.productionUpdated(order.getId());
        }

        return toResponse(materialIssueRepository.findWithHeaderById(id).orElse(locked));
    }

    /** Sửa lệnh còn APPROVED trong khi phiếu xuất đã COMPLETED (lệch do bug save entity cũ). */
    private void healOrderInProgressIfStuck(MaterialIssue issue) {
        ProductionOrder linked = issue.getProductionOrder();
        if (linked == null || linked.getId() == null) {
            return;
        }
        ProductionOrder order = productionOrderRepository.findById(linked.getId()).orElse(null);
        if (order == null || order.getStatus() != ProductionOrderStatus.APPROVED) {
            return;
        }
        BigDecimal cost = order.getActualMaterialCost() == null ? BigDecimal.ZERO : order.getActualMaterialCost();
        int advanced = productionOrderRepository.markInProgressAfterMaterialIssue(order.getId(), cost);
        if (advanced > 0 && realtimeEvents != null) {
            realtimeEvents.productionUpdated(order.getId());
        }
    }

    @Transactional
    public void cancelIfPending(MaterialIssue issue) {
        if (issue == null) {
            return;
        }
        if (issue.getStatus() == MaterialIssueStatus.COMPLETED) {
            throw ApiException.conflict("Phiếu xuất NVL đã hoàn thành — không thể hủy");
        }
        if (issue.getStatus() == MaterialIssueStatus.PENDING) {
            issue.setStatus(MaterialIssueStatus.CANCELLED);
        }
    }

    private static MaterialIssueLine toIssuedLine(
            RawMaterial material, BigDecimal qtyRequired, IssueSlice slice, int sortOrder) {
        MaterialIssueLine line = new MaterialIssueLine();
        line.setRawMaterial(material);
        line.setQtyRequired(qtyRequired);
        line.setQtyIssued(slice.qty());
        line.setRawMaterialLot(slice.lot());
        line.setSortOrder(sortOrder);
        return line;
    }

    private static BigDecimal costOf(IssueSlice slice) {
        BigDecimal price = slice.unitCost() == null ? BigDecimal.ZERO : slice.unitCost();
        return price.multiply(slice.qty()).setScale(2, RoundingMode.HALF_UP);
    }

    private MaterialIssueResponse toResponse(MaterialIssue issue) {
        List<MaterialIssueLine> persisted =
                materialIssueLineRepository.findByMaterialIssue_IdOrderBySortOrderAscIdAsc(issue.getId());
        List<MaterialIssueLine> source =
                (persisted == null || persisted.isEmpty()) && issue.getLines() != null && !issue.getLines().isEmpty()
                        ? issue.getLines()
                        : persisted;
        List<MaterialIssueLineResponse> lines = source.stream().map(MaterialIssueLineResponse::from).toList();
        return MaterialIssueResponse.from(issue, lines);
    }
}
