package com.hbsisms.feature.sales;

import java.time.Instant;
import java.util.List;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Append-only persistence for {@link OrderEvent}. */
public interface OrderEventRepository extends JpaRepository<OrderEvent, Long> {

    @EntityGraph(attributePaths = "createdBy")
    List<OrderEvent> findByOrder_IdOrderByCreatedAtAscIdAsc(Long orderId);

    /**
     * Timeline portal ({@code /me/orders}) — không fetch {@code createdBy}.
     * Sau khi save {@link OrderEvent} {@code @Immutable} (kèm lazy {@code AppUser}), EntityGraph
     * {@code createdBy} trong cùng session dễ ném {@code TransientObjectException}.
     */
    @Query(
            """
            select e from OrderEvent e
            where e.order.id = :orderId
            order by e.createdAt asc, e.id asc
            """)
    List<OrderEvent> findTimelineByOrderId(@Param("orderId") Long orderId);

    /** Ví dụ: đơn đã bị job hủy vì hết hạn thanh toán ({@code eventType = "expired"}). */
    boolean existsByOrder_IdAndEventType(Long orderId, String eventType);

    @Query("""
            select max(e.createdAt) from OrderEvent e
            where e.order.id = :orderId and e.eventType = :eventType
            """)
    Instant findLatestCreatedAt(@Param("orderId") Long orderId, @Param("eventType") String eventType);

    /**
     * Inter 4 #5 — distinct orders (placed in range) that ever recorded each funnel event_type.
     */
    @Query(
            value = """
                    select e.event_type as eventType, count(distinct e.order_id) as reachedCount
                    from hbsisms.order_event e
                    join hbsisms.sales_order o on o.id = e.order_id
                    where o.placed_at >= :fromInstant
                      and o.placed_at < :toExclusive
                      and e.event_type in (
                            'created', 'confirmed', 'preparing', 'to_ship',
                            'delivered', 'completed', 'completed_counter')
                    group by e.event_type
                    """,
            nativeQuery = true)
    List<FunnelEventCountRow> countFunnelReachedByEventType(
            @Param("fromInstant") Instant fromInstant, @Param("toExclusive") Instant toExclusive);

    /**
     * Inter 4 #6 — latest cancel/expire event per CANCELLED/EXPIRED order placed in range.
     */
    @Query(
            value = """
                    select e.event_type as eventType, e.description as description
                    from hbsisms.order_event e
                    join hbsisms.sales_order o on o.id = e.order_id
                    where o.placed_at >= :fromInstant
                      and o.placed_at < :toExclusive
                      and o.state in ('CANCELLED', 'EXPIRED')
                      and e.event_type in ('cancelled', 'expired')
                      and e.id = (
                            select e2.id
                            from hbsisms.order_event e2
                            where e2.order_id = o.id
                              and e2.event_type in ('cancelled', 'expired')
                            order by e2.created_at desc, e2.id desc
                            limit 1
                      )
                    """,
            nativeQuery = true)
    List<CancelEventRow> findLatestCancelEventsInPlacedRange(
            @Param("fromInstant") Instant fromInstant, @Param("toExclusive") Instant toExclusive);

    interface FunnelEventCountRow {
        String getEventType();

        long getReachedCount();
    }

    interface CancelEventRow {
        String getEventType();

        String getDescription();
    }
}
