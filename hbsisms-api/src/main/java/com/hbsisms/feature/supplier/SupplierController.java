package com.hbsisms.feature.supplier;

import com.hbsisms.common.web.PageRequests;
import com.hbsisms.common.web.PageResponse;
import com.hbsisms.feature.supplier.dto.SupplierOptionResponse;
import com.hbsisms.feature.supplier.dto.SupplierPriceResponse;
import com.hbsisms.feature.supplier.dto.SupplierRequest;
import com.hbsisms.feature.supplier.dto.SupplierResponse;
import com.hbsisms.feature.supplier.dto.SupplierSuggestionResponse;
import com.hbsisms.feature.supplier.dto.SupplierSummaryResponse;
import com.hbsisms.security.AuthUser;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Danh mục nhà cung cấp nguyên liệu. Không có xóa: ngừng hợp tác bằng {@code isActive=false} khi sửa. */
@RestController
@RequestMapping("/suppliers")
@PreAuthorize("hasAuthority('inventory')")
public class SupplierController {

    /**
     * Thêm / sửa / ngừng hợp tác / xóa nhà cung cấp: chỉ Chủ cửa hàng (quyền approve) và Quản trị viên.
     * Nhân viên kho (quyền inventory) chỉ xem để chọn nhà cung cấp khi lập phiếu nhập.
     */
    private static final String WRITE = "hasAnyAuthority('admin', 'approve')";

    private final SupplierService supplierService;
    private final SupplierInsightService supplierInsightService;
    private final SupplierSuggestionService supplierSuggestionService;

    public SupplierController(
            SupplierService supplierService,
            SupplierInsightService supplierInsightService,
            SupplierSuggestionService supplierSuggestionService) {
        this.supplierService = supplierService;
        this.supplierInsightService = supplierInsightService;
        this.supplierSuggestionService = supplierSuggestionService;
    }

    /** Gợi ý nên lấy nguyên liệu này từ nhà cung cấp nào (đúng hẹn, giá, giao đủ). Chỉ gợi ý, người dùng tự chọn. */
    @GetMapping("/suggestions")
    public SupplierSuggestionResponse suggestions(@RequestParam Long rawMaterialId) {
        return supplierSuggestionService.suggest(rawMaterialId);
    }

    /**
     * @param status {@code active} | {@code inactive} | bỏ trống = tất cả
     * @param group {@code cold} | {@code tray} | {@code bag} | {@code spice} | bỏ trống = tất cả
     * @param sort {@code desc} = mã mới nhất trước; bỏ trống = NCC-001 trước
     */
    @GetMapping
    public PageResponse<SupplierResponse> list(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String type,
            @RequestParam(required = false) String group,
            @RequestParam(required = false) String sort,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "" + PageRequests.DEFAULT_PAGE_SIZE) int pageSize) {
        return supplierService.search(q, status, SupplierType.fromCode(type), GoodsGroup.fromCode(group), sort, page, pageSize);
    }

    /** Danh sách gọn cho ô chọn nhà cung cấp (phiếu nhập, bộ lọc), xếp theo mã NCC-001 trước. */
    @GetMapping("/options")
    public List<SupplierOptionResponse> options() {
        return supplierService.options();
    }

    @GetMapping("/{id}")
    public SupplierResponse get(@PathVariable Long id) {
        return supplierService.get(id);
    }

    /** Trang chi tiết: số phiếu, tổng tiền đã mua, độ tin cậy giao hàng. */
    @GetMapping("/{id}/summary")
    public SupplierSummaryResponse summary(@PathVariable Long id) {
        return supplierInsightService.summary(id);
    }

    /** Giá mua từng nguyên liệu từ nhà cung cấp này (lần gần nhất, thấp nhất, cao nhất, bình quân). */
    @GetMapping("/{id}/prices")
    public List<SupplierPriceResponse> prices(@PathVariable Long id) {
        return supplierInsightService.prices(id);
    }

    @PostMapping
    @PreAuthorize(WRITE)
    @ResponseStatus(HttpStatus.CREATED)
    public SupplierResponse create(
            @Valid @RequestBody SupplierRequest request, @AuthenticationPrincipal AuthUser actor) {
        return supplierService.create(request, actor == null ? null : actor.id());
    }

    @PutMapping("/{id}")
    @PreAuthorize(WRITE)
    public SupplierResponse update(
            @PathVariable Long id,
            @Valid @RequestBody SupplierRequest request,
            @AuthenticationPrincipal AuthUser actor) {
        return supplierService.update(id, request, actor == null ? null : actor.id());
    }

    @DeleteMapping("/{id}")
    @PreAuthorize(WRITE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable Long id, @AuthenticationPrincipal AuthUser actor) {
        supplierService.delete(id, actor == null ? null : actor.id());
    }
}
