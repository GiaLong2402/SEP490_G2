package com.hbsisms.feature.storefront;

import com.hbsisms.common.exception.ApiException;
import com.hbsisms.feature.customer.Customer;
import com.hbsisms.feature.customer.CustomerRepository;
import com.hbsisms.feature.storefront.dto.CartItemQtyRequest;
import com.hbsisms.feature.storefront.dto.CartItemRequest;
import com.hbsisms.feature.storefront.dto.CartResponse;
import com.hbsisms.security.AuthUser;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Giỏ hàng web khách.
 * <ul>
 *   <li>Khách đã đăng nhập (JWT của tài khoản khách) → giỏ gắn với tài khoản; header {@code X-Cart-Session} bỏ qua.</li>
 *   <li>Chưa đăng nhập (hoặc tài khoản không phải khách) → giỏ tạm theo {@code X-Cart-Session}, như trước.</li>
 *   <li>{@code POST /carts/current/merge}: vừa đăng nhập → gộp giỏ tạm của máy vào giỏ tài khoản.</li>
 * </ul>
 */
@RestController
@RequestMapping("/carts/current")
public class CartController {

    private final CartService cartService;
    private final CustomerRepository customerRepository;

    public CartController(CartService cartService, CustomerRepository customerRepository) {
        this.cartService = cartService;
        this.customerRepository = customerRepository;
    }

    @GetMapping
    public CartResponse get(
            @AuthenticationPrincipal AuthUser user,
            @RequestHeader(value = CartService.SESSION_HEADER, required = false) String raw) {
        Customer customer = customerOf(user);
        return cartService.getOrCreate(sessionFor(customer, raw), customer);
    }

    @PostMapping("/items")
    @ResponseStatus(HttpStatus.OK)
    public CartResponse addItem(
            @AuthenticationPrincipal AuthUser user,
            @RequestHeader(value = CartService.SESSION_HEADER, required = false) String raw,
            @Valid @RequestBody CartItemRequest request) {
        Customer customer = customerOf(user);
        return cartService.addItem(sessionFor(customer, raw), customer, request.variantId(), request.qty());
    }

    @PutMapping("/items/{itemId}")
    public CartResponse updateItem(
            @AuthenticationPrincipal AuthUser user,
            @RequestHeader(value = CartService.SESSION_HEADER, required = false) String raw,
            @PathVariable Long itemId,
            @Valid @RequestBody CartItemQtyRequest request) {
        Customer customer = customerOf(user);
        return cartService.updateItemQty(sessionFor(customer, raw), customer, itemId, request.qty());
    }

    @DeleteMapping("/items/{itemId}")
    public CartResponse removeItem(
            @AuthenticationPrincipal AuthUser user,
            @RequestHeader(value = CartService.SESSION_HEADER, required = false) String raw,
            @PathVariable Long itemId) {
        Customer customer = customerOf(user);
        return cartService.removeItem(sessionFor(customer, raw), customer, itemId);
    }

    @DeleteMapping("/items")
    public CartResponse clear(
            @AuthenticationPrincipal AuthUser user,
            @RequestHeader(value = CartService.SESSION_HEADER, required = false) String raw) {
        Customer customer = customerOf(user);
        return cartService.clear(sessionFor(customer, raw), customer);
    }

    /** Vừa đăng nhập: gộp giỏ tạm (theo header, nếu có) vào giỏ tài khoản, trả về giỏ tài khoản. */
    @PostMapping("/merge")
    public CartResponse merge(
            @AuthenticationPrincipal AuthUser user,
            @RequestHeader(value = CartService.SESSION_HEADER, required = false) String raw) {
        Customer customer = customerOf(user);
        if (customer == null) {
            throw ApiException.forbidden("Vui lòng đăng nhập để dùng giỏ hàng của tài khoản");
        }
        return cartService.mergeGuestCart(raw == null || raw.isBlank() ? null : parseSession(raw), customer);
    }

    /** Tài khoản khách đang đăng nhập (null nếu chưa đăng nhập hoặc là tài khoản nội bộ). */
    private Customer customerOf(AuthUser user) {
        if (user == null) {
            return null;
        }
        return customerRepository.findByAccountUser_Id(user.id()).orElse(null);
    }

    /** Giỏ tài khoản không cần mã phiên; giỏ tạm thì bắt buộc. */
    private static UUID sessionFor(Customer customer, String raw) {
        return customer != null ? null : parseSession(raw);
    }

    private static UUID parseSession(String raw) {
        if (raw == null || raw.isBlank()) {
            throw ApiException.badRequest("Thiếu header " + CartService.SESSION_HEADER);
        }
        try {
            return UUID.fromString(raw.trim());
        } catch (IllegalArgumentException ex) {
            throw ApiException.badRequest("Header " + CartService.SESSION_HEADER + " không hợp lệ");
        }
    }
}
