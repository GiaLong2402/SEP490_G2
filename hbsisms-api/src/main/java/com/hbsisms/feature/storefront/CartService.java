package com.hbsisms.feature.storefront;

import com.hbsisms.common.exception.ApiException;
import com.hbsisms.feature.catalog.Product;
import com.hbsisms.feature.catalog.ProductVariant;
import com.hbsisms.feature.catalog.ProductVariantRepository;
import com.hbsisms.feature.customer.Customer;
import com.hbsisms.feature.customer.pricing.PriceResolver;
import com.hbsisms.feature.customer.pricing.ResolvedPrice;
import com.hbsisms.feature.inventory.StockRepository;
import com.hbsisms.feature.sales.SalesShelfLifePolicy;
import com.hbsisms.feature.storefront.dto.CartItemResponse;
import com.hbsisms.feature.storefront.dto.CartResponse;
import com.hbsisms.feature.system.AppConfigService;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * B2C cart (Inter 2 #25): add/update/remove lines; price via {@link PriceResolver}; does not hold
 * stock.
 */
@Service
@Transactional(readOnly = true)
public class CartService {

    public static final String SESSION_HEADER = "X-Cart-Session";

    private final CartRepository cartRepository;
    private final CartItemRepository cartItemRepository;
    private final ProductVariantRepository productVariantRepository;
    private final PriceResolver priceResolver;
    private final StockRepository stockRepository;
    private final AppConfigService appConfigService;
    private final Clock clock;

    public CartService(
            CartRepository cartRepository,
            CartItemRepository cartItemRepository,
            ProductVariantRepository productVariantRepository,
            PriceResolver priceResolver,
            StockRepository stockRepository,
            AppConfigService appConfigService,
            Clock clock) {
        this.cartRepository = cartRepository;
        this.cartItemRepository = cartItemRepository;
        this.productVariantRepository = productVariantRepository;
        this.priceResolver = priceResolver;
        this.stockRepository = stockRepository;
        this.appConfigService = appConfigService;
        this.clock = clock;
    }

    /** Khay bán online: chỉ tính lô còn đủ số ngày HSD tối thiểu (cùng cách đếm với checkout). */
    private long onlineAvailable(Long variantId) {
        LocalDate minExpDate = SalesShelfLifePolicy.minExpDate(
                LocalDate.now(clock), appConfigService.onlineMinShelfLifeDays());
        return stockRepository.sumAvailableByVariantExcludingExpired(variantId, minExpDate);
    }

    // ----- Giỏ khách vãng lai (theo mã phiên trên máy) — giữ để tương thích -----

    @Transactional
    public CartResponse getOrCreate(UUID sessionToken) {
        return getOrCreate(sessionToken, null);
    }

    @Transactional
    public CartResponse addItem(UUID sessionToken, Long variantId, int qty) {
        return addItem(sessionToken, null, variantId, qty);
    }

    @Transactional
    public CartResponse updateItemQty(UUID sessionToken, Long itemId, int qty) {
        return updateItemQty(sessionToken, null, itemId, qty);
    }

    @Transactional
    public CartResponse removeItem(UUID sessionToken, Long itemId) {
        return removeItem(sessionToken, null, itemId);
    }

    @Transactional
    public CartResponse clear(UUID sessionToken) {
        return clear(sessionToken, null);
    }

    // ----- customer != null → giỏ của tài khoản (bỏ qua mã phiên); null → giỏ theo mã phiên -----

    @Transactional
    public CartResponse getOrCreate(UUID sessionToken, Customer customer) {
        Cart cart = findActiveOrCreate(sessionToken, customer);
        return toResponse(reload(cart.getId()));
    }

    @Transactional
    public CartResponse addItem(UUID sessionToken, Customer customer, Long variantId, int qty) {
        requireQty(qty);
        Cart cart = findActiveOrCreate(sessionToken, customer);
        ProductVariant variant = requireSellableVariant(variantId);

        CartItem existing =
                cartItemRepository.findByCart_IdAndVariant_Id(cart.getId(), variant.getId()).orElse(null);
        if (existing != null) {
            existing.setQty(existing.getQty() + qty);
            cartItemRepository.save(existing);
        } else {
            CartItem item = new CartItem();
            item.setVariant(variant);
            item.setQty(qty);
            cart.addItem(item);
            cartRepository.save(cart);
        }
        return toResponse(reload(cart.getId()));
    }

    @Transactional
    public CartResponse updateItemQty(UUID sessionToken, Customer customer, Long itemId, int qty) {
        requireQty(qty);
        Cart cart = requireActiveCart(sessionToken, customer);
        CartItem item = cartItemRepository
                .findByIdAndCart_Id(itemId, cart.getId())
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy dòng giỏ hàng"));
        requireSellableVariant(item.getVariant().getId());
        item.setQty(qty);
        cartItemRepository.save(item);
        return toResponse(reload(cart.getId()));
    }

    @Transactional
    public CartResponse removeItem(UUID sessionToken, Customer customer, Long itemId) {
        Cart cart = requireActiveCart(sessionToken, customer);
        CartItem item = cartItemRepository
                .findByIdAndCart_Id(itemId, cart.getId())
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy dòng giỏ hàng"));
        cart.removeItem(item);
        cartRepository.save(cart);
        return toResponse(reload(cart.getId()));
    }

    @Transactional
    public CartResponse clear(UUID sessionToken, Customer customer) {
        Cart cart = requireActiveCart(sessionToken, customer);
        List<CartItem> copy = new ArrayList<>(cart.getItems());
        for (CartItem item : copy) {
            cart.removeItem(item);
        }
        cartRepository.save(cart);
        return toResponse(reload(cart.getId()));
    }

    /**
     * Sau khi đặt hàng: làm trống giỏ của tài khoản và giỏ tạm theo mã phiên (nếu có).
     * Không ném lỗi (chạy trong giao dịch đặt hàng — lỗi ở đây không được làm hỏng đơn vừa tạo).
     */
    @Transactional
    public void emptyQuietly(UUID sessionToken, Customer customer) {
        if (customer != null) {
            cartRepository
                    .findFirstWithItemsByCustomer_IdAndStatusOrderByIdDesc(customer.getId(), CartStatus.ACTIVE)
                    .ifPresent(this::removeAllItems);
        }
        if (sessionToken != null) {
            for (Cart cart :
                    cartRepository.findWithItemsBySessionTokenAndStatus(sessionToken, CartStatus.ACTIVE)) {
                removeAllItems(cart);
            }
        }
    }

    private void removeAllItems(Cart cart) {
        for (CartItem item : new ArrayList<>(cart.getItems())) {
            cart.removeItem(item);
        }
        cartRepository.save(cart);
    }

    /**
     * Khách vừa đăng nhập: gộp giỏ tạm trên máy (theo mã phiên) vào giỏ của tài khoản rồi bỏ giỏ tạm.
     * Trùng quy cách → cộng số lượng nhưng không vượt số còn bán được (không bao giờ giảm số tài khoản đã có).
     * Không có giỏ tạm / giỏ tạm trống → chỉ trả về giỏ của tài khoản.
     */
    @Transactional
    public CartResponse mergeGuestCart(UUID sessionToken, Customer customer) {
        if (customer == null) {
            throw ApiException.forbidden("Vui lòng đăng nhập để dùng giỏ hàng của tài khoản");
        }
        Cart target = findActiveOrCreate(null, customer);
        if (sessionToken == null) {
            return toResponse(reload(target.getId()));
        }
        List<Cart> guests = cartRepository.findWithItemsBySessionTokenAndStatus(sessionToken, CartStatus.ACTIVE)
                .stream()
                .filter(c -> c.getCustomer() == null && !c.getId().equals(target.getId()))
                .toList();
        if (guests.isEmpty()) {
            return toResponse(reload(target.getId()));
        }

        for (Cart guest : guests) {
            for (CartItem guestItem : new ArrayList<>(guest.getItems())) {
                ProductVariant variant = guestItem.getVariant();
                long available = onlineAvailable(variant.getId());
                CartItem existing = cartItemRepository
                        .findByCart_IdAndVariant_Id(target.getId(), variant.getId())
                        .orElse(null);
                int current = existing == null ? 0 : existing.getQty();
                int merged = (int) Math.min((long) current + guestItem.getQty(), Math.max(available, current));
                if (merged <= current) {
                    continue; // hết hàng hoặc tài khoản đã đủ số còn bán
                }
                if (existing != null) {
                    existing.setQty(merged);
                    cartItemRepository.save(existing);
                } else {
                    CartItem item = new CartItem();
                    item.setVariant(variant);
                    item.setQty(merged);
                    target.addItem(item);
                }
            }
            guest.setStatus(CartStatus.ABANDONED);
            cartRepository.save(guest);
        }
        cartRepository.save(target);
        return toResponse(reload(target.getId()));
    }

    private Cart findActiveOrCreate(UUID sessionToken, Customer customer) {
        if (customer != null) {
            return cartRepository
                    .findFirstWithItemsByCustomer_IdAndStatusOrderByIdDesc(customer.getId(), CartStatus.ACTIVE)
                    .orElseGet(() -> cartRepository.save(Cart.forCustomer(customer)));
        }
        UUID session = requireSession(sessionToken);
        return cartRepository
                .findFirstWithItemsBySessionTokenAndStatusOrderByIdDesc(session, CartStatus.ACTIVE)
                .orElseGet(() -> cartRepository.save(Cart.forSession(session)));
    }

    private Cart requireActiveCart(UUID sessionToken, Customer customer) {
        if (customer != null) {
            return cartRepository
                    .findFirstWithItemsByCustomer_IdAndStatusOrderByIdDesc(customer.getId(), CartStatus.ACTIVE)
                    .orElseThrow(() -> ApiException.notFound("Không tìm thấy giỏ hàng"));
        }
        return cartRepository
                .findFirstWithItemsBySessionTokenAndStatusOrderByIdDesc(
                        requireSession(sessionToken), CartStatus.ACTIVE)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy giỏ hàng"));
    }

    private Cart reload(Long cartId) {
        return cartRepository
                .findWithItemsByIdAndStatus(cartId, CartStatus.ACTIVE)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy giỏ hàng"));
    }

    private ProductVariant requireSellableVariant(Long variantId) {
        ProductVariant variant = productVariantRepository
                .findWithProductById(variantId)
                .orElseThrow(() -> ApiException.badRequest("Quy cách không tồn tại"));
        if (!variant.isActive()) {
            throw ApiException.badRequest("Quy cách không còn bán");
        }
        Product product = variant.getProduct();
        if (product == null || !product.isActive() || !product.isPublished()) {
            throw ApiException.badRequest("Sản phẩm chưa được đăng bán công khai");
        }
        return variant;
    }

    private CartResponse toResponse(Cart cart) {
        // Guest cart: no customer special price (customerId = null).
        Long customerId = cart.getCustomer() == null ? null : cart.getCustomer().getId();
        List<CartItemResponse> lines = new ArrayList<>();
        int totalQty = 0;
        BigDecimal totalAmount = BigDecimal.ZERO;

        for (CartItem item : cart.getItems()) {
            ProductVariant variant = item.getVariant();
            Product product = variant.getProduct();
            ResolvedPrice resolved = priceResolver.resolve(customerId, variant.getId(), item.getQty());
            BigDecimal lineTotal = resolved.unitPrice().multiply(BigDecimal.valueOf(item.getQty()));
            long available = onlineAvailable(variant.getId());
            int availableQty = (int) Math.max(0, Math.min(Integer.MAX_VALUE, available));
            totalQty += item.getQty();
            totalAmount = totalAmount.add(lineTotal);
            lines.add(new CartItemResponse(
                    item.getId(),
                    variant.getId(),
                    product.getId(),
                    product.getName(),
                    product.getSlug(),
                    product.getImageUrl(),
                    variant.getSku(),
                    variant.getPackLabel(),
                    variant.getUnitWeightG(),
                    item.getQty(),
                    availableQty,
                    resolved.unitPrice(),
                    resolved.priceBasis(),
                    lineTotal));
        }

        return new CartResponse(
                cart.getId(),
                cart.getSessionToken(),
                cart.getStatus().name(),
                lines,
                totalQty,
                totalAmount);
    }

    private static UUID requireSession(UUID sessionToken) {
        if (sessionToken == null) {
            throw ApiException.badRequest("Thiếu header " + SESSION_HEADER);
        }
        return sessionToken;
    }

    private static void requireQty(int qty) {
        if (qty < 1) {
            throw ApiException.badRequest("Số lượng khay phải ≥ 1");
        }
    }
}
