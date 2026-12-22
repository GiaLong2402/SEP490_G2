package com.hbsisms.feature.inventory;

import com.hbsisms.feature.approval.ApprovalStatus;
import com.hbsisms.feature.costing.CostingService;
import com.hbsisms.feature.inventory.dto.RawMaterialAvgCostResponse;
import com.hbsisms.feature.inventory.dto.RawMaterialLotResponse;
import com.hbsisms.feature.inventory.dto.RawMaterialRequest;
import com.hbsisms.feature.inventory.dto.RawMaterialResponse;
import jakarta.validation.Valid;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/raw-materials")
@PreAuthorize("hasAuthority('inventory')")
public class RawMaterialController {

    private final RawMaterialService rawMaterialService;
    private final RawMaterialStockService rawMaterialStockService;
    private final CostingService costingService;
    private final RawLotDiscardApprovalRepository discardApprovalRepository;

    public RawMaterialController(
            RawMaterialService rawMaterialService,
            RawMaterialStockService rawMaterialStockService,
            CostingService costingService,
            RawLotDiscardApprovalRepository discardApprovalRepository) {
        this.rawMaterialService = rawMaterialService;
        this.rawMaterialStockService = rawMaterialStockService;
        this.costingService = costingService;
        this.discardApprovalRepository = discardApprovalRepository;
    }

    @GetMapping
    public List<RawMaterialResponse> list(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) Boolean activeOnly,
            @RequestParam(required = false) Boolean lowStock,
            @RequestParam(required = false) Long storageLocationId) {
        return rawMaterialService.list(q, activeOnly, lowStock, storageLocationId);
    }

    @GetMapping("/{id}")
    public RawMaterialResponse get(@PathVariable Long id) {
        return rawMaterialService.get(id);
    }

    /** Lô NVL theo FEFO (HSD gần nhất trước); {@code availableOnly=true} chỉ lô còn tồn. */
    @GetMapping("/{id}/lots")
    public List<RawMaterialLotResponse> lots(
            @PathVariable Long id, @RequestParam(defaultValue = "false") boolean availableOnly) {
        List<RawMaterialLot> lots = rawMaterialStockService.lots(id, availableOnly);
        Map<Long, BigDecimal> pending = lots.isEmpty()
                ? Map.of()
                : discardApprovalRepository
                        .findByLotIdsAndStatus(lots.stream().map(RawMaterialLot::getId).toList(), ApprovalStatus.PENDING)
                        .stream()
                        .collect(Collectors.toMap(r -> r.getLot().getId(), RawLotDiscardApproval::getQty, BigDecimal::add));
        return lots.stream().map(l -> RawMaterialLotResponse.from(l, pending.get(l.getId()))).toList();
    }

    /** ĐG WAC liên hoàn NVL (xuất SX định giá theo số này; chưa có → avgUnitCost null). */
    @GetMapping("/{id}/avg-unit-cost")
    public RawMaterialAvgCostResponse avgUnitCost(@PathVariable Long id) {
        rawMaterialService.get(id); // 404 nếu không có
        return costingService
                .currentRawAvgUnitCost(id)
                .map(c -> new RawMaterialAvgCostResponse(id, c, "WAC"))
                .orElseGet(() -> new RawMaterialAvgCostResponse(id, null, "NONE"));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public RawMaterialResponse create(@Valid @RequestBody RawMaterialRequest request) {
        return rawMaterialService.create(request);
    }

    @PutMapping("/{id}")
    public RawMaterialResponse update(@PathVariable Long id, @Valid @RequestBody RawMaterialRequest request) {
        return rawMaterialService.update(id, request);
    }
}
