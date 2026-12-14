package com.hbsisms.feature.production;

import jakarta.persistence.LockModeType;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ProductionOrderRepository extends JpaRepository<ProductionOrder, Long> {

    @EntityGraph(attributePaths = {
        "product",
        "createdBy",
        "approvedBy",
        "materialIssue",
        "finishedVariant",
        "finishedReceipt",
        "plannedPacks",
        "plannedPacks.variant",
        "salesOrder",
        "salesOrder.sourceQuote",
        "salesOrder.sourceQuote.request"
    })
    @Query("select o from ProductionOrder o where o.id = :id")
    Optional<ProductionOrder> findWithHeaderById(@Param("id") Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from ProductionOrder o where o.id = :id")
    Optional<ProductionOrder> findByIdForUpdate(@Param("id") Long id);

    /**
     * Sau xác nhận xuất NVL — JPQL tránh Hibernate không flush {@code status} khi cùng persistence
     * context với {@link MaterialIssue} (OneToOne).
     */
    @Modifying(clearAutomatically = false, flushAutomatically = true)
    @Query("""
            update ProductionOrder o
            set o.status = com.hbsisms.feature.production.ProductionOrderStatus.IN_PROGRESS,
                o.actualMaterialCost = :actualMaterialCost
            where o.id = :id and o.status = com.hbsisms.feature.production.ProductionOrderStatus.APPROVED
            """)
    int markInProgressAfterMaterialIssue(
            @Param("id") Long id, @Param("actualMaterialCost") java.math.BigDecimal actualMaterialCost);

    /**
     * Đóng lệnh sau nhập TP — cập nhật status bằng JPQL để tránh Hibernate conflict
     * OneToOne {@code finishedReceipt} trùng instance phiếu đang khóa.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            update ProductionOrder o
            set o.status = com.hbsisms.feature.production.ProductionOrderStatus.COMPLETED
            where o.id = :id and o.status = com.hbsisms.feature.production.ProductionOrderStatus.AWAITING_RECEIPT
            """)
    int markCompletedAfterFinishedReceipt(@Param("id") Long id);

    @EntityGraph(attributePaths = {
        "product",
        "createdBy",
        "approvedBy",
        "materialIssue",
        "finishedVariant",
        "salesOrder"
    })
    @Query("""
            select o from ProductionOrder o
            where (:status is null or o.status = :status)
              and (
                :q is null or :q = ''
                or lower(o.code) like lower(concat('%', cast(:q as string), '%'))
                or lower(o.product.code) like lower(concat('%', cast(:q as string), '%'))
                or lower(o.product.name) like lower(concat('%', cast(:q as string), '%'))
              )
            """)
    Page<ProductionOrder> search(
            @Param("q") String q, @Param("status") ProductionOrderStatus status, Pageable pageable);

    /** Lệnh chờ Chủ duyệt: bản nháp (duyệt LSX). Hỏng không còn vào hàng chờ. */
    @EntityGraph(attributePaths = {
        "product",
        "createdBy",
        "approvedBy",
        "materialIssue",
        "finishedVariant",
        "salesOrder",
        "defectSubmittedBy"
    })
    @Query("""
            select o from ProductionOrder o
            where o.status = com.hbsisms.feature.production.ProductionOrderStatus.DRAFT
              and (
                :q is null or :q = ''
                or lower(o.code) like lower(concat('%', cast(:q as string), '%'))
                or lower(o.product.code) like lower(concat('%', cast(:q as string), '%'))
                or lower(o.product.name) like lower(concat('%', cast(:q as string), '%'))
              )
            """)
    Page<ProductionOrder> searchAwaitingApproval(@Param("q") String q, Pageable pageable);

    List<ProductionOrder> findBySalesOrder_Id(Long salesOrderId);

    /** Inbox giá bán: LSX hoàn tất gần nhất trước. */
    @EntityGraph(attributePaths = {"product", "finishedVariant"})
    org.springframework.data.domain.Page<ProductionOrder> findByStatusOrderByIdDesc(
            ProductionOrderStatus status, Pageable pageable);

    @Query("select o.id from ProductionOrder o where o.salesOrder.id = :salesOrderId order by o.id")
    List<Long> findIdsBySalesOrderId(@Param("salesOrderId") Long salesOrderId);

    /** Task 59 — lệnh SX hoàn thành mới nhất gắn quy cách TP. */
    Optional<ProductionOrder> findFirstByFinishedVariant_IdAndStatusOrderByIdDesc(
            Long finishedVariantId, ProductionOrderStatus status);

    @EntityGraph(attributePaths = {"materialIssue", "finishedVariant", "finishedReceipt"})
    @Query("""
            select o from ProductionOrder o
            where o.status = com.hbsisms.feature.production.ProductionOrderStatus.COMPLETED
              and o.finishedDate is not null
              and o.finishedDate >= :fromDate
              and o.finishedDate <= :toDate
            order by o.id asc
            """)
    List<ProductionOrder> findCompletedWithFinishedDateBetween(
            @Param("fromDate") LocalDate fromDate, @Param("toDate") LocalDate toDate);

    @EntityGraph(attributePaths = {"finishedVariant", "finishedReceipt"})
    List<ProductionOrder> findByCostClosedPeriodId(Long costClosedPeriodId);

    /** Màn phân bổ OH: lệnh mới hoàn thành trước. */
    @EntityGraph(attributePaths = {"finishedVariant", "finishedReceipt"})
    List<ProductionOrder> findByCostClosedPeriodIdOrderByFinishedDateDescIdDesc(Long costClosedPeriodId);
}
