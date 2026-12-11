package com.hbsisms.feature.sales;

import com.hbsisms.feature.sales.dto.CarrierStopSuggestResponse;
import com.hbsisms.feature.sales.dto.DeliveryFeeRuleInputRequest;
import com.hbsisms.feature.sales.dto.DeliveryFeeRuleResponse;
import com.hbsisms.feature.sales.dto.ShippingCarrierInputRequest;
import com.hbsisms.feature.sales.dto.ShippingCarrierResponse;
import com.hbsisms.feature.sales.dto.ShippingCarrierStopInputRequest;
import com.hbsisms.feature.sales.dto.ShippingCarrierStopResponse;
import com.hbsisms.feature.sales.dto.ShippingQuoteResponse;
import com.hbsisms.feature.sales.dto.StaffShipperOptionResponse;
import jakarta.validation.Valid;
import java.math.BigDecimal;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Quote phí giao + CRUD bảng bậc km / danh bạ nhà xe (admin). */
@RestController
@RequestMapping("/shipping")
public class ShippingController {

    private final ShippingFeeService shippingFeeService;
    private final DeliveryFeeRuleRepository feeRuleRepository;
    private final DeliveryFeeRuleAdminService feeRuleAdminService;
    private final ShippingCarrierService shippingCarrierService;

    public ShippingController(
            ShippingFeeService shippingFeeService,
            DeliveryFeeRuleRepository feeRuleRepository,
            DeliveryFeeRuleAdminService feeRuleAdminService,
            ShippingCarrierService shippingCarrierService) {
        this.shippingFeeService = shippingFeeService;
        this.feeRuleRepository = feeRuleRepository;
        this.feeRuleAdminService = feeRuleAdminService;
        this.shippingCarrierService = shippingCarrierService;
    }

    /**
     * Web khách và form nhân viên dùng chung.
     * Ưu tiên {@code addressId}; nếu thiếu thì dùng {@code distanceKm} (vd. địa chỉ nhập nhanh).
     */
    @GetMapping("/quote")
    public ShippingQuoteResponse quote(
            @RequestParam(required = false) Long addressId,
            @RequestParam(required = false) BigDecimal distanceKm,
            @RequestParam(required = false) BigDecimal latitude,
            @RequestParam(required = false) BigDecimal longitude,
            @RequestParam(required = false, defaultValue = "0") BigDecimal subtotal) {
        if (addressId != null) {
            return shippingFeeService.quoteForAddress(addressId, subtotal);
        }
        if (latitude != null && longitude != null) {
            return shippingFeeService.quoteForPoint(latitude, longitude, subtotal, distanceKm);
        }
        if (distanceKm != null) {
            return shippingFeeService.quote(distanceKm, true, subtotal);
        }
        throw com.hbsisms.common.exception.ApiException.badRequest(
                "Thiếu addressId, tọa độ (lat/lng) hoặc distanceKm");
    }

    @GetMapping("/fee-rules")
    @PreAuthorize("hasAuthority('admin')")
    public List<DeliveryFeeRuleResponse> listRules() {
        // Đồng bộ bậc từ ngưỡng nhà xe → «Giao xa nhất» mỗi lần mở màn admin.
        feeRuleAdminService.syncBusTiersToMaxDeliveryKm();
        return feeRuleRepository.findAllByOrderBySortOrderAscIdAsc().stream()
                .map(DeliveryFeeRuleResponse::from)
                .toList();
    }

    /**
     * Bảng phí/cước tham chiếu (chỉ dòng active) — staff báo giá & portal khách xem trước khi cọc.
     * Không chạy sync admin.
     */
    @GetMapping("/fee-rules/reference")
    public List<DeliveryFeeRuleResponse> referenceRules() {
        return feeRuleRepository.findByActiveTrueOrderBySortOrderAscIdAsc().stream()
                .map(DeliveryFeeRuleResponse::from)
                .toList();
    }

    @PostMapping("/fee-rules")
    @PreAuthorize("hasAuthority('admin')")
    public DeliveryFeeRuleResponse createRule(@Valid @RequestBody DeliveryFeeRuleInputRequest request) {
        return DeliveryFeeRuleResponse.from(feeRuleAdminService.create(request));
    }

    @PutMapping("/fee-rules/{id}")
    @PreAuthorize("hasAuthority('admin')")
    public DeliveryFeeRuleResponse updateRule(
            @PathVariable Long id, @Valid @RequestBody DeliveryFeeRuleInputRequest request) {
        return DeliveryFeeRuleResponse.from(feeRuleAdminService.update(id, request));
    }

    @DeleteMapping("/fee-rules/{id}")
    @PreAuthorize("hasAuthority('admin')")
    public void deleteRule(@PathVariable Long id) {
        feeRuleAdminService.delete(id);
    }

    /** Danh bạ nhà xe — mặc định chỉ active (form giao hàng); admin xem tất cả với {@code activeOnly=false}. */
    @GetMapping("/carriers")
    @PreAuthorize("hasAnyAuthority('orders', 'inventory', 'admin')")
    public List<ShippingCarrierResponse> listCarriers(
            @RequestParam(required = false, defaultValue = "true") boolean activeOnly) {
        return shippingCarrierService.list(activeOnly).stream()
                .map(c -> ShippingCarrierResponse.from(c, shippingCarrierService.listStops(c.getId())))
                .toList();
    }

    /** Gợi ý nhà xe + điểm dừng gần khách nhất cho chuyến giao (đặt trước /carriers/{id}). */
    @GetMapping("/carriers/suggest-for-delivery")
    @PreAuthorize("hasAnyAuthority('orders', 'inventory', 'admin')")
    public List<CarrierStopSuggestResponse> suggestForDelivery(@RequestParam Long deliveryId) {
        return shippingCarrierService.suggestForDelivery(deliveryId);
    }

    @PostMapping("/carriers")
    @PreAuthorize("hasAuthority('admin')")
    public ShippingCarrierResponse createCarrier(@Valid @RequestBody ShippingCarrierInputRequest request) {
        return ShippingCarrierResponse.from(shippingCarrierService.create(request), List.of());
    }

    @PutMapping("/carriers/{id}")
    @PreAuthorize("hasAuthority('admin')")
    public ShippingCarrierResponse updateCarrier(
            @PathVariable Long id, @Valid @RequestBody ShippingCarrierInputRequest request) {
        ShippingCarrier carrier = shippingCarrierService.update(id, request);
        return ShippingCarrierResponse.from(carrier, shippingCarrierService.listStops(id));
    }

    @DeleteMapping("/carriers/{id}")
    @PreAuthorize("hasAuthority('admin')")
    public void deleteCarrier(@PathVariable Long id) {
        shippingCarrierService.delete(id);
    }

    @GetMapping("/carriers/{id}/stops")
    @PreAuthorize("hasAnyAuthority('orders', 'inventory', 'admin')")
    public List<ShippingCarrierStopResponse> listStops(@PathVariable Long id) {
        return shippingCarrierService.listStops(id).stream()
                .map(ShippingCarrierStopResponse::from)
                .toList();
    }

    @PostMapping("/carriers/{id}/stops")
    @PreAuthorize("hasAuthority('admin')")
    public ShippingCarrierStopResponse createStop(
            @PathVariable Long id, @Valid @RequestBody ShippingCarrierStopInputRequest request) {
        return ShippingCarrierStopResponse.from(shippingCarrierService.createStop(id, request));
    }

    @PutMapping("/carriers/{id}/stops/{stopId}")
    @PreAuthorize("hasAuthority('admin')")
    public ShippingCarrierStopResponse updateStop(
            @PathVariable Long id,
            @PathVariable Long stopId,
            @Valid @RequestBody ShippingCarrierStopInputRequest request) {
        return ShippingCarrierStopResponse.from(shippingCarrierService.updateStop(id, stopId, request));
    }

    @DeleteMapping("/carriers/{id}/stops/{stopId}")
    @PreAuthorize("hasAuthority('admin')")
    public void deleteStop(@PathVariable Long id, @PathVariable Long stopId) {
        shippingCarrierService.deleteStop(id, stopId);
    }

    /** Nhân viên đang hoạt động — chọn người giao. */
    @GetMapping("/staff-options")
    @PreAuthorize("hasAnyAuthority('orders', 'inventory', 'admin')")
    public List<StaffShipperOptionResponse> staffOptions() {
        return shippingCarrierService.staffOptions();
    }
}
