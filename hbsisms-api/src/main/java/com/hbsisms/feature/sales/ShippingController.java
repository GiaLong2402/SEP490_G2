package com.hbsisms.feature.sales;

import com.hbsisms.feature.sales.dto.DeliveryFeeRuleInputRequest;
import com.hbsisms.feature.sales.dto.DeliveryFeeRuleResponse;
import com.hbsisms.feature.sales.dto.ShippingQuoteResponse;
import jakarta.validation.Valid;
import java.math.BigDecimal;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Quote phí giao + CRUD bảng bậc km (admin). */
@RestController
@RequestMapping("/shipping")
public class ShippingController {

    private final ShippingFeeService shippingFeeService;
    private final DeliveryFeeRuleRepository feeRuleRepository;

    public ShippingController(
            ShippingFeeService shippingFeeService, DeliveryFeeRuleRepository feeRuleRepository) {
        this.shippingFeeService = shippingFeeService;
        this.feeRuleRepository = feeRuleRepository;
    }

    /**
     * Web khách và form nhân viên dùng chung.
     * Ưu tiên {@code addressId}; nếu thiếu thì dùng {@code distanceKm} (vd. địa chỉ nhập nhanh).
     */
    @GetMapping("/quote")
    public ShippingQuoteResponse quote(
            @RequestParam(required = false) Long addressId,
            @RequestParam(required = false) BigDecimal distanceKm,
            @RequestParam(required = false, defaultValue = "0") BigDecimal subtotal) {
        if (addressId != null) {
            return shippingFeeService.quoteForAddress(addressId, subtotal);
        }
        if (distanceKm != null) {
            return shippingFeeService.quote(distanceKm, true, subtotal);
        }
        throw com.hbsisms.common.exception.ApiException.badRequest("Thiếu addressId hoặc distanceKm");
    }

    @GetMapping("/fee-rules")
    @PreAuthorize("hasAuthority('admin')")
    public List<DeliveryFeeRuleResponse> listRules() {
        return feeRuleRepository.findAllByOrderBySortOrderAscIdAsc().stream()
                .map(DeliveryFeeRuleResponse::from)
                .toList();
    }

    @PostMapping("/fee-rules")
    @PreAuthorize("hasAuthority('admin')")
    public DeliveryFeeRuleResponse createRule(@Valid @RequestBody DeliveryFeeRuleInputRequest request) {
        DeliveryFeeRule rule = new DeliveryFeeRule();
        apply(rule, request);
        return DeliveryFeeRuleResponse.from(feeRuleRepository.save(rule));
    }

    @PutMapping("/fee-rules/{id}")
    @PreAuthorize("hasAuthority('admin')")
    public DeliveryFeeRuleResponse updateRule(
            @PathVariable Long id, @Valid @RequestBody DeliveryFeeRuleInputRequest request) {
        DeliveryFeeRule rule = feeRuleRepository
                .findById(id)
                .orElseThrow(() -> com.hbsisms.common.exception.ApiException.notFound("Không tìm thấy bậc phí"));
        apply(rule, request);
        return DeliveryFeeRuleResponse.from(feeRuleRepository.save(rule));
    }

    private static void apply(DeliveryFeeRule rule, DeliveryFeeRuleInputRequest request) {
        rule.setFromKm(request.fromKm());
        rule.setToKm(request.toKm());
        rule.setFee(request.fee());
        rule.setPerKmOver(request.perKmOver());
        rule.setActive(request.active() == null || request.active());
        rule.setSortOrder(request.sortOrder() == null ? 0 : request.sortOrder());
    }
}
