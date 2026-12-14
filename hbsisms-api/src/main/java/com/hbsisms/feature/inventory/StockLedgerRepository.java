package com.hbsisms.feature.inventory;

import java.time.Instant;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface StockLedgerRepository extends JpaRepository<StockLedger, Long> {

    @Query("""
            select distinct e from StockLedger e
            join fetch e.variant v
            join fetch v.product
            left join fetch e.lot
            left join fetch e.location l
            left join fetch l.warehouse
            left join fetch e.toLocation tl
            left join fetch tl.warehouse
            left join fetch e.createdBy
            order by e.createdAt desc, e.id desc
            """)
    List<StockLedger> findAllWithDetailsOrderByCreatedAtDesc();

    @Query("""
            select distinct e from StockLedger e
            join fetch e.variant v
            join fetch v.product
            left join fetch e.lot
            where e.refType = :refType and e.refId = :refId
            order by e.id asc
            """)
    List<StockLedger> findByRefTypeAndRefIdWithDetails(
            @Param("refType") String refType, @Param("refId") Long refId);

    /** Chỉ id + associations lazy — dùng tính net HOLD trong cùng tx với đơn (tránh join-fetch xung đột). */
    @Query("""
            select e from StockLedger e
            where e.refType = :refType and e.refId = :refId
            order by e.id asc
            """)
    List<StockLedger> findByRefTypeAndRefIdForAllocation(
            @Param("refType") String refType, @Param("refId") Long refId);

    /**
     * Lô thành phẩm nhập từ phiếu gắn lệnh SX của đơn — dùng reclaim hold về đúng đơn đặt trước.
     */
    @Query("""
            select distinct e.lot.id from StockLedger e
            where e.entryType = com.hbsisms.feature.inventory.LedgerEntryType.IN
              and e.refType = 'goods_receipt'
              and e.lot is not null
              and e.refId in (
                    select gr.id from com.hbsisms.feature.inventory.GoodsReceipt gr
                    where gr.productionOrderId in (
                          select po.id from com.hbsisms.feature.production.ProductionOrder po
                          where po.salesOrder.id = :salesOrderId
                    )
              )
            """)
    List<Long> findLotIdsReceivedForSalesOrder(@Param("salesOrderId") Long salesOrderId);

    /** Mọi bút toán sales_order trên các lô (để tính net HOLD theo đơn khác). */
    @Query("""
            select e from StockLedger e
            where e.lot.id in :lotIds
              and e.refType = 'sales_order'
            order by e.id asc
            """)
    List<StockLedger> findSalesOrderEntriesForLots(@Param("lotIds") List<Long> lotIds);

    @Query("""
            select e from StockLedger e
            where e.refType = 'sales_order'
              and e.entryType = com.hbsisms.feature.inventory.LedgerEntryType.OUT
              and e.createdAt >= :fromInclusive
              and e.createdAt < :toExclusive
            """)
    List<StockLedger> findSalesOutBetween(
            @Param("fromInclusive") Instant fromInclusive, @Param("toExclusive") Instant toExclusive);

    /** Đơn đã có xuất kho OUT — dùng phân biệt hoàn đủ (hủy sớm) vs hoàn % (giao thất bại sau xuất). */
    @Query("""
            select case when count(e) > 0 then true else false end from StockLedger e
            where e.refType = 'sales_order'
              and e.refId = :orderId
              and e.entryType = com.hbsisms.feature.inventory.LedgerEntryType.OUT
            """)
    boolean existsOutForSalesOrder(@Param("orderId") Long orderId);
}
