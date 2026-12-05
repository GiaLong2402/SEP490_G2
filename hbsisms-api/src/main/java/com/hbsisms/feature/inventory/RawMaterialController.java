package com.hbsisms.feature.inventory;

import com.hbsisms.security.AuthUser;
import com.hbsisms.feature.costing.CostingService;
import com.hbsisms.feature.inventory.dto.PurchasePriceApplyRequest;
import com.hbsisms.feature.inventory.dto.PurchasePriceApplyResponse;
import com.hbsisms.feature.inventory.dto.PurchasePriceAsOfResponse;
import com.hbsisms.feature.inventory.dto.PurchasePriceHistoryResponse;
import com.hbsisms.feature.inventory.dto.RawMaterialAvgCostResponse;
import com.hbsisms.feature.inventory.dto.RawMaterialLotResponse;
import com.hbsisms.feature.inventory.dto.RawMaterialRequest;
import com.hbsisms.feature.inventory.dto.RawMaterialResponse;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.util.List;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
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
    private final PurchasePriceService purchasePriceService;

    public RawMaterialController(
            RawMaterialService rawMaterialService,
            RawMaterialStockService rawMaterialStockService,
            CostingService costingService,
            PurchasePriceService purchasePriceService) {
        this.rawMaterialService = rawMaterialService;
        this.rawMaterialStockService = rawMaterialStockService;
        this.costingService = costingService;
        this.purchasePriceService = purchasePriceService;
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
        return rawMaterialStockService.lots(id, availableOnly).stream().map(RawMaterialLotResponse::from).toList();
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

    /** Lịch sử giá mua NVL theo ngày hiệu lực. */
    @GetMapping("/{id}/purchase-price-history")
    public List<PurchasePriceHistoryResponse> purchasePriceHistory(@PathVariable Long id) {
        return purchasePriceService.history(id);
    }

    /** Giá mua áp dụng tại ngày (mặc định hôm nay) — gợi ý đơn giá khi nhập kho. */
    @GetMapping("/{id}/purchase-price")
    public PurchasePriceAsOfResponse purchasePriceAsOf(
            @PathVariable Long id,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return purchasePriceService.asOf(id, date);
    }

    /** Áp giá mua mới (+ revalue WAC tồn mở nếu còn SL). */
    @PostMapping("/{id}/purchase-price")
    @ResponseStatus(HttpStatus.CREATED)
    public PurchasePriceApplyResponse applyPurchasePrice(
            @PathVariable Long id,
            @Valid @RequestBody PurchasePriceApplyRequest request,
            @AuthenticationPrincipal AuthUser actor) {
        Long actorId = actor == null ? null : actor.id();
        return purchasePriceService.apply(id, request, actorId);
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
