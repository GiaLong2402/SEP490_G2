package com.hbsisms.feature.storefront;

import com.hbsisms.common.web.PageResponse;
import com.hbsisms.feature.customer.Customer;
import com.hbsisms.feature.customer.MeCustomerResolver;
import com.hbsisms.feature.payment.payos.dto.PayosLinkResponse;
import com.hbsisms.feature.storefront.dto.MeOrderCancelRequest;
import com.hbsisms.feature.storefront.dto.MeOrderDetailResponse;
import com.hbsisms.security.AuthUser;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Inter 2 #29 list/detail + #30 cancel unpaid (`/me/orders`). */
@RestController
@RequestMapping("/me/orders")
public class MeOrderController {

    private final MeCustomerResolver meCustomerResolver;
    private final MeOrderService meOrderService;

    public MeOrderController(MeCustomerResolver meCustomerResolver, MeOrderService meOrderService) {
        this.meCustomerResolver = meCustomerResolver;
        this.meOrderService = meOrderService;
    }

    @GetMapping
    public PageResponse<MeOrderDetailResponse> list(
            @AuthenticationPrincipal AuthUser user,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "100") int pageSize) {
        return meOrderService.listMine(customer(user), page, pageSize);
    }

    @GetMapping("/{code}")
    public MeOrderDetailResponse get(@AuthenticationPrincipal AuthUser user, @PathVariable String code) {
        return meOrderService.getMine(customer(user), code);
    }

    @PostMapping("/{code}/cancel")
    public MeOrderDetailResponse cancel(
            @AuthenticationPrincipal AuthUser user,
            @PathVariable String code,
            @Valid @RequestBody MeOrderCancelRequest request) {
        return meOrderService.cancelMine(customer(user), code, request.reason());
    }

    /** Khách xác nhận đã nhận hàng (DELIVERED → COMPLETED). */
    @PostMapping("/{code}/confirm-received")
    public MeOrderDetailResponse confirmReceived(
            @AuthenticationPrincipal AuthUser user, @PathVariable String code) {
        return meOrderService.confirmReceivedMine(customer(user), code);
    }

    /** Link PayOS thu đúng tiền cọc (đơn đặt trước). */
    @PostMapping("/{code}/deposit-payos-link")
    @ResponseStatus(HttpStatus.CREATED)
    public PayosLinkResponse createDepositPayosLink(
            @AuthenticationPrincipal AuthUser user, @PathVariable String code) {
        return meOrderService.createDepositPayosLink(customer(user), code);
    }

    /** Link PayOS thanh toán đủ đơn thường (từ báo giá / chưa có link). */
    @PostMapping("/{code}/payos-link")
    @ResponseStatus(HttpStatus.CREATED)
    public PayosLinkResponse createOrderPayosLink(
            @AuthenticationPrincipal AuthUser user, @PathVariable String code) {
        return meOrderService.createOrderPayosLink(customer(user), code);
    }

    /** Link PayOS tất toán phần còn lại (đơn đặt trước đã đủ hàng). */
    @PostMapping("/{code}/balance-payos-link")
    @ResponseStatus(HttpStatus.CREATED)
    public PayosLinkResponse createBalancePayosLink(
            @AuthenticationPrincipal AuthUser user, @PathVariable String code) {
        return meOrderService.createBalancePayosLink(customer(user), code);
    }

    private Customer customer(AuthUser user) {
        return meCustomerResolver.requireForUser(user.id());
    }
}
