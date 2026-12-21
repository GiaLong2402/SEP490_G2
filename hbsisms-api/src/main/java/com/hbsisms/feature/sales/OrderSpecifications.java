package com.hbsisms.feature.sales;

import com.hbsisms.common.text.Strings;
import com.hbsisms.feature.payment.PayDirection;
import com.hbsisms.feature.payment.PayTxnStatus;
import com.hbsisms.feature.payment.Payment;
import com.hbsisms.feature.payment.PaymentStatus;
import jakarta.persistence.criteria.JoinType;
import java.math.BigDecimal;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.data.jpa.domain.Specification;

final class OrderSpecifications {

    private static final char LIKE_ESCAPE = '\\';
    /** Ngày đặt trên UI theo giờ Việt Nam — không dùng UTC (lệch ~7h). */
    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");

    private static final Set<PaymentStatus> AWAITING_PAYMENT_STATUSES =
            EnumSet.of(PaymentStatus.UNPAID, PaymentStatus.WAITING);
    private static final Set<PaymentStatus> PREPARE_PAYMENT_STATUSES =
            EnumSet.of(PaymentStatus.PAID);

    private OrderSpecifications() {
    }

    static Specification<SalesOrder> search(
            String keyword,
            OrderState state,
            OrderType orderType,
            PaymentStatus paymentStatus,
            SaleChannel channel,
            AllocationStatus allocationStatus,
            Long customerId,
            Long placedBy,
            Long variantId,
            FulfillmentMethod fulfillmentMethod,
            LocalDate placedFrom,
            LocalDate placedTo,
            LocalDate deliveryFrom,
            LocalDate deliveryTo,
            String timeWindow,
            OrderListGroup group,
            boolean excludeRefunded) {
        List<Specification<SalesOrder>> specs = new ArrayList<>();
        // Fetch join cho list (thay EntityGraph trên findAll Spec — tránh Spec bị bỏ qua).
        specs.add(withListFetches());
        String q = Strings.trimToNull(keyword);
        if (q != null) {
            specs.add(keywordSpec(q));
        }
        if (state != null) {
            specs.add((root, query, cb) -> cb.equal(root.get("state"), state));
        }
        if (orderType != null) {
            specs.add((root, query, cb) -> cb.equal(root.get("orderType"), orderType));
        }
        if (paymentStatus != null) {
            specs.add((root, query, cb) -> cb.equal(root.get("paymentStatus"), paymentStatus));
        } else if (excludeRefunded) {
            specs.add((root, query, cb) -> cb.notEqual(root.get("paymentStatus"), PaymentStatus.REFUNDED));
        }
        if (channel != null) {
            specs.add((root, query, cb) -> cb.equal(root.get("channel"), channel));
        }
        if (allocationStatus != null) {
            specs.add((root, query, cb) -> cb.equal(root.get("allocationStatus"), allocationStatus));
        }
        if (customerId != null) {
            specs.add((root, query, cb) -> cb.equal(root.get("customer").get("id"), customerId));
        }
        if (placedBy != null) {
            specs.add((root, query, cb) -> cb.equal(root.get("placedBy").get("id"), placedBy));
        }
        if (variantId != null) {
            specs.add(hasVariant(variantId));
        }
        if (fulfillmentMethod != null) {
            specs.add((root, query, cb) -> cb.equal(root.get("fulfillmentMethod"), fulfillmentMethod));
        }
        if (placedFrom != null) {
            Instant from = placedFrom.atStartOfDay(VN).toInstant();
            specs.add((root, query, cb) -> cb.greaterThanOrEqualTo(root.get("placedAt"), from));
        }
        if (placedTo != null) {
            Instant to = placedTo.plusDays(1).atStartOfDay(VN).toInstant();
            specs.add((root, query, cb) -> cb.lessThan(root.get("placedAt"), to));
        }
        String window = Strings.trimToNull(timeWindow);
        if (deliveryFrom != null || deliveryTo != null || window != null) {
            specs.add(hasDeliveryMatching(deliveryFrom, deliveryTo, window));
        }
        if (group != null) {
            specs.add(groupSpec(group));
        }
        return specs.isEmpty() ? (root, query, cb) -> cb.conjunction() : Specification.allOf(specs);
    }

    /** Filter dùng chung cho /orders/counts (không gồm state/group). */
    static Specification<SalesOrder> sharedFilters(
            String keyword,
            OrderType orderType,
            PaymentStatus paymentStatus,
            SaleChannel channel,
            AllocationStatus allocationStatus,
            Long customerId,
            Long placedBy,
            Long variantId,
            FulfillmentMethod fulfillmentMethod,
            LocalDate placedFrom,
            LocalDate placedTo,
            LocalDate deliveryFrom,
            LocalDate deliveryTo,
            String timeWindow,
            boolean excludeRefunded) {
        return search(
                keyword,
                null,
                orderType,
                paymentStatus,
                channel,
                allocationStatus,
                customerId,
                placedBy,
                variantId,
                fulfillmentMethod,
                placedFrom,
                placedTo,
                deliveryFrom,
                deliveryTo,
                timeWindow,
                null,
                excludeRefunded);
    }

    /** Đơn có ít nhất một dòng thuộc variant. */
    private static Specification<SalesOrder> hasVariant(Long variantId) {
        return (root, query, cb) -> {
            Subquery<Long> sq = query.subquery(Long.class);
            Root<SalesOrderLine> line = sq.from(SalesOrderLine.class);
            sq.select(line.get("id"));
            sq.where(
                    cb.equal(line.get("order").get("id"), root.get("id")),
                    cb.equal(line.get("variant").get("id"), variantId));
            return cb.exists(sq);
        };
    }

    static Specification<SalesOrder> groupSpec(OrderListGroup group) {
        return switch (group) {
            case AWAITING_PAYMENT -> (root, query, cb) -> cb.and(
                    root.get("paymentStatus").in(AWAITING_PAYMENT_STATUSES),
                    cb.notEqual(root.get("state"), OrderState.CANCELLED));
            case AWAITING_PREPARE -> (root, query, cb) -> cb.and(
                    cb.equal(root.get("state"), OrderState.CONFIRMED),
                    root.get("paymentStatus").in(PREPARE_PAYMENT_STATUSES),
                    cb.equal(root.get("allocationStatus"), AllocationStatus.FULL));
            case PREPARING -> (root, query, cb) -> cb.equal(root.get("state"), OrderState.PREPARING);
            case READY -> (root, query, cb) -> cb.equal(root.get("state"), OrderState.TO_SHIP);
            case DELIVERING -> hasDeliveryState(DeliveryState.GOING);
            case DELIVERY_FAILED -> deliveryFailedOpen();
            case NEEDS_REFUND -> (root, query, cb) ->
                    cb.equal(root.get("paymentStatus"), PaymentStatus.REFUND_PENDING);
            case COMPLETED -> (root, query, cb) -> cb.equal(root.get("state"), OrderState.COMPLETED);
            case CANCELLED -> (root, query, cb) -> cb.equal(root.get("state"), OrderState.CANCELLED);
            case VOID_FORFEIT -> voidRetained(false);
            case VOID_PARTIAL -> voidRetained(true);
            case REVENUE -> (root, query, cb) -> cb.or(
                    cb.and(
                            cb.equal(root.get("state"), OrderState.COMPLETED),
                            cb.notEqual(root.get("paymentStatus"), PaymentStatus.REFUNDED)),
                    voidRetainedPredicate(root, query, cb, null));
        };
    }

    /**
     * Đơn hủy/hết hạn còn giữ lại tiền — cùng công thức {@code SalesOrderRepository#aggregateCompletedRevenue}:
     * đã thu = Σ IN SUCCESS (0 thì lấy {@code paid_amount}), giữ lại = đã thu − Σ REFUND SUCCESS,
     * {@code REFUND_PENDING} coi như giữ 0. {@code partial} = đã hoàn một phần, ngược lại = chưa hoàn đồng nào.
     */
    private static Specification<SalesOrder> voidRetained(boolean partial) {
        return (root, query, cb) -> voidRetainedPredicate(root, query, cb, partial);
    }

    /** {@code partial == null}: mọi đơn hủy còn giữ tiền (mất cọc + hoàn một phần). */
    private static Predicate voidRetainedPredicate(
            Root<SalesOrder> root,
            jakarta.persistence.criteria.CriteriaQuery<?> query,
            jakarta.persistence.criteria.CriteriaBuilder cb,
            Boolean partial) {
        Subquery<BigDecimal> paidIn = paymentSum(query, cb, root, PayDirection.IN);
        Subquery<BigDecimal> refunded = paymentSum(query, cb, root, PayDirection.REFUND);
        var paidInOrZero = cb.coalesce(paidIn, BigDecimal.ZERO);
        var collected = cb.<BigDecimal>selectCase()
                .when(cb.greaterThan(paidInOrZero, BigDecimal.ZERO), paidInOrZero)
                .otherwise(cb.coalesce(root.<BigDecimal>get("paidAmount"), BigDecimal.ZERO));
        var refundedOrZero = cb.coalesce(refunded, BigDecimal.ZERO);
        List<Predicate> preds = new ArrayList<>(List.of(
                root.get("state").in(OrderState.CANCELLED, OrderState.EXPIRED),
                cb.notEqual(root.get("paymentStatus"), PaymentStatus.REFUND_PENDING),
                cb.greaterThan(collected, refundedOrZero)));
        if (partial != null) {
            preds.add(partial
                    ? cb.greaterThan(refundedOrZero, BigDecimal.ZERO)
                    : cb.lessThanOrEqualTo(refundedOrZero, BigDecimal.ZERO));
        }
        return cb.and(preds.toArray(Predicate[]::new));
    }

    private static Subquery<BigDecimal> paymentSum(
            jakarta.persistence.criteria.CriteriaQuery<?> query,
            jakarta.persistence.criteria.CriteriaBuilder cb,
            Root<SalesOrder> root,
            PayDirection direction) {
        Subquery<BigDecimal> sq = query.subquery(BigDecimal.class);
        Root<Payment> p = sq.from(Payment.class);
        sq.select(cb.sum(p.<BigDecimal>get("amount")));
        sq.where(
                cb.equal(p.get("order").get("id"), root.get("id")),
                cb.equal(p.get("direction"), direction),
                cb.equal(p.get("status"), PayTxnStatus.SUCCESS));
        return sq;
    }

    /**
     * Có delivery failed, đơn chưa hoàn tất/hủy, và không còn delivery ready/going
     * (chưa tạo đợt giao lại / chưa xử lý tiếp).
     */
    private static Specification<SalesOrder> deliveryFailedOpen() {
        return Specification.allOf(
                (root, query, cb) -> cb.and(
                        cb.notEqual(root.get("state"), OrderState.COMPLETED),
                        cb.notEqual(root.get("state"), OrderState.CANCELLED)),
                hasDeliveryState(DeliveryState.FAILED),
                Specification.not(hasDeliveryState(DeliveryState.READY)),
                Specification.not(hasDeliveryState(DeliveryState.GOING)));
    }

    private static Specification<SalesOrder> hasDeliveryMatching(
            LocalDate deliveryFrom, LocalDate deliveryTo, String timeWindow) {
        return (root, query, cb) -> {
            Subquery<Long> sq = query.subquery(Long.class);
            Root<Delivery> delivery = sq.from(Delivery.class);
            sq.select(delivery.get("id"));
            List<Predicate> preds = new ArrayList<>();
            preds.add(cb.equal(delivery.get("order").get("id"), root.get("id")));
            if (deliveryFrom != null) {
                preds.add(cb.greaterThanOrEqualTo(delivery.get("scheduledDate"), deliveryFrom));
            }
            if (deliveryTo != null) {
                preds.add(cb.lessThanOrEqualTo(delivery.get("scheduledDate"), deliveryTo));
            }
            if (timeWindow != null) {
                preds.add(cb.equal(delivery.get("timeWindow"), timeWindow));
            }
            sq.where(preds.toArray(Predicate[]::new));
            if (query != null
                    && query.getResultType() != Long.class
                    && query.getResultType() != long.class) {
                query.distinct(true);
            }
            return cb.exists(sq);
        };
    }

    private static Specification<SalesOrder> hasDeliveryState(DeliveryState state) {
        return (root, query, cb) -> {
            Subquery<Long> sq = query.subquery(Long.class);
            Root<Delivery> delivery = sq.from(Delivery.class);
            sq.select(delivery.get("id"));
            sq.where(
                    cb.equal(delivery.get("order").get("id"), root.get("id")),
                    cb.equal(delivery.get("state"), state));
            if (query != null
                    && query.getResultType() != Long.class
                    && query.getResultType() != long.class) {
                query.distinct(true);
            }
            return cb.exists(sq);
        };
    }

    private static Specification<SalesOrder> withListFetches() {
        return (root, query, cb) -> {
            if (query != null && query.getResultType() != Long.class && query.getResultType() != long.class) {
                root.fetch("customer", JoinType.LEFT);
                root.fetch("placedBy", JoinType.LEFT);
                query.distinct(true);
            }
            return cb.conjunction();
        };
    }

    /** Tìm theo mã đơn, tên khách (snapshot/hiện tại), mã KH, SĐT, MST. */
    private static Specification<SalesOrder> keywordSpec(String keyword) {
        String pattern = "%" + Strings.escapeLike(keyword.toLowerCase(Locale.ROOT)) + "%";
        return (root, query, cb) -> {
            if (query != null) {
                query.distinct(true);
            }
            var customer = root.join("customer", JoinType.LEFT);
            return cb.or(
                    cb.like(cb.lower(root.get("code")), pattern, LIKE_ESCAPE),
                    cb.like(cb.lower(root.get("customerName")), pattern, LIKE_ESCAPE),
                    cb.like(cb.lower(customer.get("name")), pattern, LIKE_ESCAPE),
                    cb.like(cb.lower(customer.get("code")), pattern, LIKE_ESCAPE),
                    cb.like(cb.lower(customer.get("phone")), pattern, LIKE_ESCAPE),
                    cb.like(cb.lower(customer.get("taxCode")), pattern, LIKE_ESCAPE));
        };
    }
}
