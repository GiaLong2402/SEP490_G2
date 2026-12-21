package com.hbsisms.feature.sales;

import com.hbsisms.feature.payment.PaymentStatus;
import jakarta.persistence.LockModeType;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Persistence for {@link SalesOrder}. */
public interface SalesOrderRepository
        extends JpaRepository<SalesOrder, Long>, JpaSpecificationExecutor<SalesOrder> {

    /**
     * Bucket doanh thu / COGS đơn {@code COMPLETED} theo {@code date_trunc} (day|month|year).
     * Doanh thu = {@code total − hoàn SUCCESS}; đơn {@code REFUNDED} lấy tiền còn giữ (IN − REFUND)
     * để phần cọc giữ lại vẫn tính. COGS tỉ lệ theo doanh thu nhận diện.
     * Đơn {@code CANCELLED/EXPIRED}: doanh thu = tiền giữ lại (IN − REFUND, {@code REFUND_PENDING} = 0),
     * COGS 0, không đếm vào {@code orderCount} — khớp {@link OrderGrossMath#retainedOnVoid}.
     */
    @Query(
            value = """
                    with order_pay as (
                        select
                            p.order_id,
                            coalesce(sum(case when p.direction = 'IN' and p.status = 'SUCCESS'
                                then p.amount else 0 end), 0) as paid_in,
                            coalesce(sum(case when p.direction = 'REFUND' and p.status = 'SUCCESS'
                                then p.amount else 0 end), 0) as paid_refund
                        from hbsisms.payment p
                        group by p.order_id
                    ),
                    order_buckets as (
                        select
                            (date_trunc(:truncUnit, o.placed_at at time zone 'Asia/Ho_Chi_Minh')
                                at time zone 'Asia/Ho_Chi_Minh') as bucket_start,
                            o.id as order_id,
                            o.total as order_total,
                            (o.state <> 'COMPLETED') as voided,
                            coalesce(op.paid_refund, 0) as refunded,
                            coalesce(nullif(op.paid_in, 0), o.paid_amount, 0) as collected,
                            case
                                when o.state <> 'COMPLETED' then
                                    case
                                        when o.payment_status = 'REFUND_PENDING' then 0
                                        else greatest(
                                            0,
                                            coalesce(nullif(op.paid_in, 0), o.paid_amount, 0)
                                                - coalesce(op.paid_refund, 0))
                                    end
                                when o.payment_status = 'REFUNDED' then
                                    greatest(
                                        0,
                                        case
                                            when coalesce(op.paid_refund, 0) > 0 then
                                                coalesce(op.paid_in, 0) - coalesce(op.paid_refund, 0)
                                            else coalesce(o.paid_amount, 0)
                                        end)
                                else
                                    greatest(0, o.total - coalesce(op.paid_refund, 0))
                            end as revenue
                        from hbsisms.sales_order o
                        left join order_pay op on op.order_id = o.id
                        where o.state in ('COMPLETED', 'CANCELLED', 'EXPIRED')
                          and o.placed_at >= :fromInstant
                          and o.placed_at < :toExclusive
                    ),
                    order_cogs as (
                        select
                            ob.order_id,
                            coalesce(sum(coalesce(l.final_unit_cost, l.unit_cost, 0) * l.qty_khay), 0) as cogs
                        from order_buckets ob
                        left join hbsisms.sales_order_line l on l.order_id = ob.order_id
                        group by ob.order_id
                    )
                    select
                        ob.bucket_start as bucketStart,
                        coalesce(sum(ob.revenue), 0) as revenue,
                        coalesce(sum(
                            case
                                when ob.voided then 0
                                when ob.order_total > 0 then oc.cogs * (ob.revenue / ob.order_total)
                                else 0
                            end
                        ), 0) as cogs,
                        count(*) filter (where ob.revenue > 0 and not ob.voided) as orderCount,
                        coalesce(sum(ob.revenue) filter (where ob.voided), 0) as voidRetained,
                        count(*) filter (where ob.voided and ob.revenue > 0 and ob.refunded <= 0) as voidForfeitCount,
                        coalesce(sum(ob.revenue) filter (where ob.voided and ob.refunded <= 0), 0) as voidForfeitAmount,
                        count(*) filter (where ob.voided and ob.revenue > 0 and ob.refunded > 0) as voidPartialCount,
                        coalesce(sum(ob.revenue) filter (where ob.voided and ob.refunded > 0), 0) as voidPartialAmount,
                        count(*) filter (where ob.voided and ob.collected > 0 and ob.revenue <= 0) as voidFullRefundCount,
                        coalesce(sum(ob.collected) filter (where ob.voided), 0) as voidCollected
                    from order_buckets ob
                    join order_cogs oc on oc.order_id = ob.order_id
                    group by ob.bucket_start
                    order by ob.bucket_start
                    """,
            nativeQuery = true)
    List<RevenueBucketRow> aggregateCompletedRevenue(
            @Param("fromInstant") Instant fromInstant,
            @Param("toExclusive") Instant toExclusive,
            @Param("truncUnit") String truncUnit);

    /** Projection for {@link #aggregateCompletedRevenue}. */
    interface RevenueBucketRow {
        Instant getBucketStart();

        BigDecimal getRevenue();

        BigDecimal getCogs();

        long getOrderCount();

        /** Phần {@link #getRevenue()} đến từ tiền giữ lại của đơn hủy / hết hạn. */
        BigDecimal getVoidRetained();

        /** Đơn hủy giữ lại tiền mà không hoàn đồng nào (mất cọc / không hoàn). */
        long getVoidForfeitCount();

        BigDecimal getVoidForfeitAmount();

        /** Đơn hủy đã hoàn một phần — phần còn giữ lại. */
        long getVoidPartialCount();

        BigDecimal getVoidPartialAmount();

        /** Đơn hủy đã thu tiền nhưng hoàn hết / đang chờ hoàn (giữ 0). */
        long getVoidFullRefundCount();

        /** Tổng tiền đã thu của mọi đơn hủy / hết hạn trong bucket. */
        BigDecimal getVoidCollected();
    }

    /**
     * Top variants trên đơn {@code COMPLETED} trong khoảng — sort/limit ở service.
     * Line được scale theo tỉ lệ doanh thu nhận diện / total (đã trừ hoàn, giữ cọc).
     */
    @Query(
            value = """
                    with order_pay as (
                        select
                            p.order_id,
                            coalesce(sum(case when p.direction = 'IN' and p.status = 'SUCCESS'
                                then p.amount else 0 end), 0) as paid_in,
                            coalesce(sum(case when p.direction = 'REFUND' and p.status = 'SUCCESS'
                                then p.amount else 0 end), 0) as paid_refund
                        from hbsisms.payment p
                        group by p.order_id
                    ),
                    order_factor as (
                        select
                            o.id as order_id,
                            case
                                when o.total <= 0 then 0
                                when o.payment_status = 'REFUNDED' then
                                    greatest(
                                        0,
                                        case
                                            when coalesce(op.paid_refund, 0) > 0 then
                                                coalesce(op.paid_in, 0) - coalesce(op.paid_refund, 0)
                                            else coalesce(o.paid_amount, 0)
                                        end) / o.total
                                else
                                    greatest(0, o.total - coalesce(op.paid_refund, 0)) / o.total
                            end as factor
                        from hbsisms.sales_order o
                        left join order_pay op on op.order_id = o.id
                        where o.state = 'COMPLETED'
                          and o.placed_at >= :fromInstant
                          and o.placed_at < :toExclusive
                    )
                    select
                        v.id as variantId,
                        p.name as productName,
                        v.sku as sku,
                        v.pack_label as packLabel,
                        coalesce(sum(l.qty_khay * f.factor), 0) as qtyKhay,
                        coalesce(sum(l.line_total * f.factor), 0) as revenue,
                        coalesce(sum((l.line_total - coalesce(l.final_unit_cost, l.unit_cost, 0) * l.qty_khay) * f.factor), 0) as profit
                    from order_factor f
                    join hbsisms.sales_order_line l on l.order_id = f.order_id
                    join hbsisms.product_variant v on v.id = l.variant_id
                    join hbsisms.product p on p.id = v.product_id
                    where f.factor > 0
                    group by v.id, p.name, v.sku, v.pack_label
                    """,
            nativeQuery = true)
    List<TopProductRow> aggregateTopProducts(
            @Param("fromInstant") Instant fromInstant, @Param("toExclusive") Instant toExclusive);

    interface TopProductRow {
        Long getVariantId();

        String getProductName();

        String getSku();

        String getPackLabel();

        /** Postgres {@code sum} may surface as {@link BigDecimal}. */
        Number getQtyKhay();

        BigDecimal getRevenue();

        BigDecimal getProfit();
    }

    /**
     * Top khách trên đơn {@code COMPLETED} — walk-in ({@code customer_id} null) gộp một nhóm.
     * Doanh thu/lãi đã trừ hoàn (cọc giữ lại vẫn tính).
     */
    @Query(
            value = """
                    with order_pay as (
                        select
                            p.order_id,
                            coalesce(sum(case when p.direction = 'IN' and p.status = 'SUCCESS'
                                then p.amount else 0 end), 0) as paid_in,
                            coalesce(sum(case when p.direction = 'REFUND' and p.status = 'SUCCESS'
                                then p.amount else 0 end), 0) as paid_refund
                        from hbsisms.payment p
                        group by p.order_id
                    ),
                    order_stats as (
                        select
                            o.id as order_id,
                            o.customer_id as customer_id,
                            o.customer_name as customer_name,
                            o.order_type as order_type,
                            o.total as order_total,
                            (o.state <> 'COMPLETED') as voided,
                            case
                                when o.state <> 'COMPLETED' then
                                    case
                                        when o.payment_status = 'REFUND_PENDING' then 0
                                        else greatest(
                                            0,
                                            coalesce(nullif(op.paid_in, 0), o.paid_amount, 0)
                                                - coalesce(op.paid_refund, 0))
                                    end
                                when o.payment_status = 'REFUNDED' then
                                    greatest(
                                        0,
                                        case
                                            when coalesce(op.paid_refund, 0) > 0 then
                                                coalesce(op.paid_in, 0) - coalesce(op.paid_refund, 0)
                                            else coalesce(o.paid_amount, 0)
                                        end)
                                else
                                    greatest(0, o.total - coalesce(op.paid_refund, 0))
                            end as revenue,
                            coalesce(sum(l.line_total - coalesce(l.final_unit_cost, l.unit_cost, 0) * l.qty_khay), 0) as gross_profit
                        from hbsisms.sales_order o
                        left join order_pay op on op.order_id = o.id
                        left join hbsisms.sales_order_line l on l.order_id = o.id
                        where o.state in ('COMPLETED', 'CANCELLED', 'EXPIRED')
                          and o.placed_at >= :fromInstant
                          and o.placed_at < :toExclusive
                        group by o.id, o.customer_id, o.customer_name, o.order_type, o.total, o.state,
                                 o.payment_status, o.paid_amount, op.paid_in, op.paid_refund
                    )
                    select
                        os.customer_id as customerId,
                        coalesce(max(c.name), max(os.customer_name), 'Khách vãng lai') as customerName,
                        max(os.order_type) as orderType,
                        count(*) filter (where os.revenue > 0 and not os.voided) as orderCount,
                        coalesce(sum(os.revenue), 0) as revenue,
                        coalesce(sum(
                            case
                                when os.voided then os.revenue
                                when os.order_total > 0 then os.gross_profit * (os.revenue / os.order_total)
                                else 0
                            end
                        ), 0) as profit
                    from order_stats os
                    left join hbsisms.customer c on c.id = os.customer_id
                    group by os.customer_id
                    """,
            nativeQuery = true)
    List<TopCustomerRow> aggregateTopCustomers(
            @Param("fromInstant") Instant fromInstant, @Param("toExclusive") Instant toExclusive);

    interface TopCustomerRow {
        Long getCustomerId();

        String getCustomerName();

        String getOrderType();

        /** Postgres {@code count} may surface as {@link Long} or {@link BigInteger}. */
        Number getOrderCount();

        BigDecimal getRevenue();

        BigDecimal getProfit();
    }

    Optional<SalesOrder> findByCode(String code);

    /** Khóa ghi bi quan (pessimistic) (SELECT ... FOR UPDATE) — gọi trong transaction trước khi đọc chi tiết/đổi trạng thái. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from SalesOrder o where o.id = :id")
    Optional<SalesOrder> findByIdForUpdate(@Param("id") Long id);

    /** Inbox Chủ — đơn chờ hoàn tiền / lệch tiền. */
    List<SalesOrder> findByPaymentStatusOrderByUpdatedAtDesc(PaymentStatus paymentStatus);

    /**
     * Ứng viên soạn hàng ngày: đã thu + giữ đủ + đang trong luồng chuẩn bị/giao.
     * Lọc theo ngày giao nằm ở service (không giao hoặc có chuyến khớp ngày).
     */
    @EntityGraph(attributePaths = {"customer"})
    @Query("""
            select o from SalesOrder o
            where o.state in :states
              and o.paymentStatus = :paymentStatus
              and o.allocationStatus = :allocationStatus
            order by o.code asc
            """)
    List<SalesOrder> findForDailyPicking(
            @Param("states") Collection<OrderState> states,
            @Param("paymentStatus") PaymentStatus paymentStatus,
            @Param("allocationStatus") AllocationStatus allocationStatus);

    Optional<SalesOrder> findFirstBySourceQuote_Id(Long quoteId);

    /** Đơn đặt trước chờ cọc đã quá hạn. */
    @Query("""
            select o from SalesOrder o
            where o.preorder = true
              and o.state = com.hbsisms.feature.sales.OrderState.PENDING
              and o.paymentStatus = com.hbsisms.feature.payment.PaymentStatus.UNPAID
              and o.depositDueAt is not null
              and o.depositDueAt < :now
            """)
    List<SalesOrder> findOverduePreorderDeposits(@Param("now") Instant now);

    /** Đơn đặt trước còn hạn cọc nhưng sắp đến hạn (nhắc khách). */
    @Query("""
            select o from SalesOrder o
            where o.preorder = true
              and o.state = com.hbsisms.feature.sales.OrderState.PENDING
              and o.paymentStatus = com.hbsisms.feature.payment.PaymentStatus.UNPAID
              and o.depositDueAt is not null
              and o.depositDueAt > :now
              and o.depositDueAt <= :warnBefore
            order by o.depositDueAt asc
            """)
    List<SalesOrder> findPreorderDepositsNeedingRemind(
            @Param("now") Instant now, @Param("warnBefore") Instant warnBefore);

    /** Đơn đặt trước đang SX — dùng reconcile khi nhập TP xong nhưng chưa sang chờ tất toán. */
    @Query("""
            select o from SalesOrder o
            where o.preorder = true
              and o.state = com.hbsisms.feature.sales.OrderState.IN_PRODUCTION
            order by o.id asc
            """)
    List<SalesOrder> findInProductionPreorders();

    /** Đã trả đủ nhưng còn Chờ tất toán — reconcile sang Đang chuẩn bị. */
    @Query("""
            select o from SalesOrder o
            where o.preorder = true
              and o.state = com.hbsisms.feature.sales.OrderState.AWAITING_SETTLEMENT
              and o.paymentStatus = com.hbsisms.feature.payment.PaymentStatus.PAID
            order by o.id asc
            """)
    List<SalesOrder> findAwaitingSettlementFullyPaidPreorders();

    /** Chờ tất toán, mới cọc — job nhắc / tự hủy quá hạn tất toán. */
    @Query("""
            select o from SalesOrder o
            where o.preorder = true
              and o.state = com.hbsisms.feature.sales.OrderState.AWAITING_SETTLEMENT
              and o.paymentStatus = com.hbsisms.feature.payment.PaymentStatus.DEPOSITED
            order by o.id asc
            """)
    List<SalesOrder> findAwaitingSettlementDepositedPreorders();

    @EntityGraph(attributePaths = {"customer", "shipAddress", "placedBy", "approvedBy", "sourceQuote"})
    Optional<SalesOrder> findByCodeAndCustomer_Id(String code, Long customerId);

    @EntityGraph(attributePaths = {"customer", "shipAddress"})
    Page<SalesOrder> findByCustomer_IdOrderByPlacedAtDescIdDesc(Long customerId, Pageable pageable);

    @EntityGraph(attributePaths = {"customer", "shipAddress", "placedBy", "approvedBy", "sourceQuote"})
    Optional<SalesOrder> findWithHeaderById(Long id);

    @Query("""
            select distinct o from SalesOrder o
            left join fetch o.lines l
            left join fetch l.variant v
            left join fetch v.product
            left join fetch o.customer
            left join fetch o.shipAddress
            left join fetch o.placedBy
            left join fetch o.approvedBy
            left join fetch o.sourceQuote
            where o.id = :id
            """)
    Optional<SalesOrder> findWithDetailsById(@Param("id") Long id);

    /**
     * List + filter qua {@link JpaSpecificationExecutor#findAll}.
     * Không gắn {@code @EntityGraph} ở đây — trên một số bản Spring Data, EntityGraph trên
     * {@code findAll(Specification, Pageable)} làm Specification không được áp (lọc bị bỏ).
     * Fetch customer/placedBy nằm trong {@link OrderSpecifications}.
     */

    @Query("select o.code from SalesOrder o where o.code like concat(:prefix, '%')")
    List<String> findCodesByPrefix(@Param("prefix") String prefix);

    /** Đơn còn hold và đã quá hạn — dùng cho job hết hạn thanh toán / giữ Sales. */
    @Query("""
            select o from SalesOrder o
            where o.holdExpiresAt is not null
              and o.holdExpiresAt < :now
              and o.state <> com.hbsisms.feature.sales.OrderState.CANCELLED
              and o.state <> com.hbsisms.feature.sales.OrderState.EXPIRED
            """)
    List<SalesOrder> findExpiredHolds(@Param("now") Instant now);

    /**
     * Đơn giao tận nơi đã giao đủ, chờ khách xác nhận nhận hàng, và thời điểm giao đủ cuối
     * ({@code max(delivery.deliveredAt)}) đã quá {@code cutoff} — job tự COMPLETED.
     */
    @Query("""
            select o from SalesOrder o
            where o.state = com.hbsisms.feature.sales.OrderState.DELIVERED
              and o.fulfillmentMethod <> com.hbsisms.feature.sales.FulfillmentMethod.PICKUP
              and (
                    select max(d.deliveredAt) from Delivery d
                    where d.order = o
                      and d.state = com.hbsisms.feature.sales.DeliveryState.DELIVERED
                      and d.deliveredAt is not null
              ) <= :cutoff
            """)
    List<SalesOrder> findDeliveredAwaitingReceiptPast(@Param("cutoff") Instant cutoff);

    /** Đơn Sales sắp hết hạn giữ — báo trước (event). */
    @Query("""
            select o from SalesOrder o
            where o.holdExpiresAt is not null
              and o.holdExpiresAt > :now
              and o.holdExpiresAt <= :warnBefore
              and o.state <> com.hbsisms.feature.sales.OrderState.CANCELLED
              and o.state <> com.hbsisms.feature.sales.OrderState.EXPIRED
              and o.paymentStatus in (
                    com.hbsisms.feature.payment.PaymentStatus.UNPAID,
                    com.hbsisms.feature.payment.PaymentStatus.WAITING)
            """)
    List<SalesOrder> findHoldsNeedingWarn(
            @Param("now") Instant now, @Param("warnBefore") Instant warnBefore);

    long countByStateIn(Collection<OrderState> states);

    /** Tổng giá trị đơn trong ngày; đơn hủy / hết hạn chỉ tính tiền giữ lại (xem {@link OrderGrossMath#retainedOnVoid}). */
    @Query(
            value = """
                    with order_pay as (
                        select
                            p.order_id,
                            coalesce(sum(case when p.direction = 'IN' and p.status = 'SUCCESS'
                                then p.amount else 0 end), 0) as paid_in,
                            coalesce(sum(case when p.direction = 'REFUND' and p.status = 'SUCCESS'
                                then p.amount else 0 end), 0) as paid_refund
                        from hbsisms.payment p
                        group by p.order_id
                    )
                    select coalesce(sum(
                        case
                            when o.state not in ('CANCELLED', 'EXPIRED') then o.total
                            when o.payment_status = 'REFUND_PENDING' then 0
                            else greatest(
                                0,
                                coalesce(nullif(op.paid_in, 0), o.paid_amount, 0)
                                    - coalesce(op.paid_refund, 0))
                        end), 0)
                    from hbsisms.sales_order o
                    left join order_pay op on op.order_id = o.id
                    where o.placed_at >= :from
                      and o.placed_at < :to
                    """,
            nativeQuery = true)
    java.math.BigDecimal sumRevenueBetween(@Param("from") Instant from, @Param("to") Instant to);

    @EntityGraph(attributePaths = {"customer"})
    @Query("""
            select o from SalesOrder o
            where o.state not in :excluded
            order by o.placedAt desc, o.id desc
            """)
    List<SalesOrder> findRecentExcluding(
            @Param("excluded") Collection<OrderState> excluded,
            org.springframework.data.domain.Pageable pageable);

    /** Inter 4 #5 — count orders by current state in placed_at range. */
    @Query("""
            select o.state, count(o)
            from SalesOrder o
            where o.placedAt >= :fromInstant
              and o.placedAt < :toExclusive
            group by o.state
            """)
    List<Object[]> countByStateInPlacedRange(
            @Param("fromInstant") Instant fromInstant, @Param("toExclusive") Instant toExclusive);

    /**
     * Inter 4 #6 — average hours from placed_at to first complete event
     * ({@code completed} / {@code completed_counter}) for COMPLETED orders in range.
     */
    @Query(
            value = """
                    select avg(extract(epoch from (c.completed_at - o.placed_at)) / 3600.0)
                    from hbsisms.sales_order o
                    join lateral (
                        select e.created_at as completed_at
                        from hbsisms.order_event e
                        where e.order_id = o.id
                          and e.event_type in ('completed', 'completed_counter')
                        order by e.created_at asc, e.id asc
                        limit 1
                    ) c on true
                    where o.state = 'COMPLETED'
                      and o.placed_at >= :fromInstant
                      and o.placed_at < :toExclusive
                    """,
            nativeQuery = true)
    Double averageCompleteHours(
            @Param("fromInstant") Instant fromInstant, @Param("toExclusive") Instant toExclusive);

    /**
     * Inter 4 #6 — average hours from placed_at to latest cancel/expire event
     * for CANCELLED/EXPIRED orders in range.
     */
    @Query(
            value = """
                    select avg(extract(epoch from (c.ended_at - o.placed_at)) / 3600.0)
                    from hbsisms.sales_order o
                    join lateral (
                        select e.created_at as ended_at
                        from hbsisms.order_event e
                        where e.order_id = o.id
                          and e.event_type in ('cancelled', 'expired')
                        order by e.created_at desc, e.id desc
                        limit 1
                    ) c on true
                    where o.state in ('CANCELLED', 'EXPIRED')
                      and o.placed_at >= :fromInstant
                      and o.placed_at < :toExclusive
                    """,
            nativeQuery = true)
    Double averageCancelHours(
            @Param("fromInstant") Instant fromInstant, @Param("toExclusive") Instant toExclusive);

    /**
     * COGS / lãi gộp theo đơn — JPQL {@code Object[]} tránh native alias Postgres
     * (camelCase bị fold → interface projection null → FE luôn 0đ).
     * [0]=orderId, [1]=cogs, [2]=grossProfit.
     */
    @Query("""
            select l.order.id,
                   coalesce(sum(coalesce(l.finalUnitCost, coalesce(l.unitCost, 0)) * l.qtyKhay), 0),
                   coalesce(sum(l.lineTotal - coalesce(l.finalUnitCost, coalesce(l.unitCost, 0)) * l.qtyKhay), 0)
            from SalesOrderLine l
            where l.order.id in :orderIds
            group by l.order.id
            """)
    List<Object[]> aggregateGrossByOrderIds(@Param("orderIds") Collection<Long> orderIds);
}
