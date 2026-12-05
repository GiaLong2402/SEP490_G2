package com.hbsisms.feature.sales;

import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Persistence for {@link SalesOrderLine}. */
public interface SalesOrderLineRepository extends JpaRepository<SalesOrderLine, Long> {

    List<SalesOrderLine> findByOrder_IdOrderByIdAsc(Long orderId);

    /**
     * Dòng còn thiếu phân bổ — ưu tiên sau nhập thành phẩm.
     * Gồm đơn đã trả đủ ({@code PAID}) và đơn đặt trước đã cọc ({@code DEPOSITED}).
     */
    @Query("""
            select l from SalesOrderLine l
            join fetch l.order o
            join fetch l.variant
            where l.outstandingQty > 0
              and o.paymentStatus in (
                    com.hbsisms.feature.payment.PaymentStatus.PAID,
                    com.hbsisms.feature.payment.PaymentStatus.DEPOSITED)
              and o.state <> com.hbsisms.feature.sales.OrderState.CANCELLED
            order by o.placedAt asc, l.id asc
            """)
    List<SalesOrderLine> findOutstandingPaidLines();

    @Query("""
            select coalesce(sum(l.outstandingQty), 0) from SalesOrderLine l
            where l.order.id = :orderId
            """)
    int sumOutstandingByOrderId(@Param("orderId") Long orderId);

    @Query("""
            select l from SalesOrderLine l
            join fetch l.variant
            where l.order.id in :orderIds
            """)
    List<SalesOrderLine> findByOrder_IdIn(@Param("orderIds") Collection<Long> orderIds);

    @Query("""
            select l from SalesOrderLine l
            join fetch l.variant
            where l.variant.id in :variantIds
              and l.finalUnitCost is not null
            """)
    List<SalesOrderLine> findByVariant_IdInAndFinalUnitCostIsNotNull(
            @Param("variantIds") Collection<Long> variantIds);
}
