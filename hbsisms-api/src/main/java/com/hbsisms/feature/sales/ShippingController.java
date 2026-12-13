package com.hbsisms.feature.sales;

import com.hbsisms.feature.sales.dto.CarrierStopSuggestResponse;
import com.hbsisms.feature.sales.dto.DeliveryFeeRuleInputRequest;
import com.hbsisms.feature.sales.dto.DeliveryFeeRuleResponse;
import com.hbsisms.feature.sales.dto.ShippingCarrierDriverInputRequest;
import com.hbsisms.feature.sales.dto.ShippingCarrierDriverResponse;
import com.hbsisms.feature.sales.dto.ShippingCarrierInputRequest;
import com.hbsisms.feature.sales.dto.ShippingCarrierResponse;
import com.hbsisms.feature.sales.dto.ShippingCarrierStopInputRequest;
import com.hbsisms.feature.sales.dto.ShippingCarrierStopResponse;
import com.hbsisms.feature.sales.dto.ShippingQuoteResponse;
import com.hbsisms.feature.sales.dto.StaffShipperOptionResponse;
import jakarta.validation.Valid;
import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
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
        Set<Long> idsWithDeliveries = shippingCarrierService.idsWithDeliveries();
        return shippingCarrierService.list(activeOnly).stream()
                .map(carrier -> toCarrierResponse(carrier, idsWithDeliveries))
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
        return ShippingCarrierResponse.from(shippingCarrierService.create(request), List.of(), List.of(), false);
    }

    @PutMapping("/carriers/{id}")
    @PreAuthorize("hasAuthority('admin')")
    public ShippingCarrierResponse updateCarrier(
            @PathVariable Long id, @Valid @RequestBody ShippingCarrierInputRequest request) {
        return toCarrierResponse(
                shippingCarrierService.update(id, request), shippingCarrierService.idsWithDeliveries());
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

    @GetMapping("/carriers/{id}/drivers")
    @PreAuthorize("hasAnyAuthority('orders', 'inventory', 'admin')")
    public List<ShippingCarrierDriverResponse> listDrivers(@PathVariable Long id) {
        return shippingCarrierService.listDrivers(id).stream()
                .map(ShippingCarrierDriverResponse::from)
                .toList();
    }

    /** Người bắt đầu giao cũng thêm được tài xế mới (nhập tại chỗ, lưu vào danh bạ); sửa / xóa chỉ admin. */
    @PostMapping("/carriers/{id}/drivers")
    @PreAuthorize("hasAnyAuthority('orders', 'inventory', 'admin')")
    public ShippingCarrierDriverResponse createDriver(
            @PathVariable Long id, @Valid @RequestBody ShippingCarrierDriverInputRequest request) {
        return ShippingCarrierDriverResponse.from(shippingCarrierService.createDriver(id, request));
    }

    @PutMapping("/carriers/{id}/drivers/{driverId}")
    @PreAuthorize("hasAuthority('admin')")
    public ShippingCarrierDriverResponse updateDriver(
            @PathVariable Long id,
            @PathVariable Long driverId,
            @Valid @RequestBody ShippingCarrierDriverInputRequest request) {
        return ShippingCarrierDriverResponse.from(shippingCarrierService.updateDriver(id, driverId, request));
    }

    @DeleteMapping("/carriers/{id}/drivers/{driverId}")
    @PreAuthorize("hasAuthority('admin')")
    public void deleteDriver(@PathVariable Long id, @PathVariable Long driverId) {
        shippingCarrierService.deleteDriver(id, driverId);
    }

    private ShippingCarrierResponse toCarrierResponse(ShippingCarrier carrier, Set<Long> idsWithDeliveries) {
        return ShippingCarrierResponse.from(
                carrier,
                shippingCarrierService.listStops(carrier.getId()),
                shippingCarrierService.listDrivers(carrier.getId()),
                idsWithDeliveries.contains(carrier.getId()));
    }

    /** Nhân viên đang hoạt động — chọn người giao. */
    @GetMapping("/staff-options")
    @PreAuthorize("hasAnyAuthority('orders', 'inventory', 'admin')")
    public List<StaffShipperOptionResponse> staffOptions() {
        return shippingCarrierService.staffOptions();
    }
}
