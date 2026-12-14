package com.hbsisms.feature.storefront;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CartRepository extends JpaRepository<Cart, Long> {

    /** Giỏ tạm theo mã phiên (mới nhất nếu lỡ có nhiều ACTIVE cùng token). */
    @EntityGraph(attributePaths = {"items", "items.variant", "items.variant.product"})
    Optional<Cart> findFirstWithItemsBySessionTokenAndStatusOrderByIdDesc(
            UUID sessionToken, CartStatus status);

    /** Mọi giỏ ACTIVE cùng mã phiên — dùng khi dọn sau checkout / gộp. */
    @EntityGraph(attributePaths = {"items", "items.variant", "items.variant.product"})
    List<Cart> findWithItemsBySessionTokenAndStatus(UUID sessionToken, CartStatus status);

    @EntityGraph(attributePaths = {"items", "items.variant", "items.variant.product"})
    Optional<Cart> findWithItemsByIdAndStatus(Long id, CartStatus status);

    /** Giỏ đang dùng của một khách đã đăng nhập (mới nhất nếu lỡ có nhiều). */
    @EntityGraph(attributePaths = {"items", "items.variant", "items.variant.product"})
    Optional<Cart> findFirstWithItemsByCustomer_IdAndStatusOrderByIdDesc(Long customerId, CartStatus status);
}
