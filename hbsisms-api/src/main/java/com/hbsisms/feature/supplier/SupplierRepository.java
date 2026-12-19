package com.hbsisms.feature.supplier;

import com.hbsisms.feature.inventory.GoodsReceiptLine;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface SupplierRepository extends JpaRepository<Supplier, Long>, JpaSpecificationExecutor<Supplier> {

    boolean existsByNameKey(String nameKey);

    boolean existsByNameKeyAndIdNot(String nameKey, Long id);

    /** Ô chọn nhà cung cấp: theo mã NCC-001, NCC-002… (mã sinh tăng theo id). */
    List<Supplier> findAllByOrderByIdAsc();

    @Query("select s.code from Supplier s where s.code like 'NCC-%'")
    List<String> findAllCodes();

    /** [supplierId, số phiếu chưa hủy, lần nhập gần nhất] cho các nhà cung cấp trong trang. */
    @Query("""
            select r.supplier.id, count(r), max(coalesce(r.completedAt, r.receivedAt))
            from GoodsReceipt r
            where r.supplier.id in :ids
              and (r.status is null or r.status <> com.hbsisms.feature.inventory.ReceiptStatus.CANCELLED)
            group by r.supplier.id
            """)
    List<Object[]> receiptStats(@Param("ids") Collection<Long> ids);

    // ---- Trang chi tiết nhà cung cấp ----

    /** [trạng thái phiếu, số phiếu, lần nhập đầu, lần nhập gần nhất] theo trạng thái. */
    @Query("""
            select r.status, count(r), min(coalesce(r.completedAt, r.receivedAt)), max(coalesce(r.completedAt, r.receivedAt))
            from GoodsReceipt r
            where r.supplier.id = :id
            group by r.status
            """)
    List<Object[]> receiptStatusStats(@Param("id") Long id);

    /** Phiếu còn chờ mà ngày hẹn giao trước {@code before}. */
    @Query("""
            select count(r) from GoodsReceipt r
            where r.supplier.id = :id
              and r.status = com.hbsisms.feature.inventory.ReceiptStatus.PENDING
              and r.expectedDate < :before
            """)
    long countOverdue(@Param("id") Long id, @Param("before") LocalDate before);

    /** [kết quả giao hàng, số phiếu, tổng số ngày sớm / trễ]. */
    @Query("""
            select r.deliveryStatus, count(r), coalesce(sum(r.deliveryDays), 0)
            from GoodsReceipt r
            where r.supplier.id = :id
              and r.deliveryStatus in (com.hbsisms.feature.inventory.DeliveryStatus.EARLY,
                  com.hbsisms.feature.inventory.DeliveryStatus.ON_TIME, com.hbsisms.feature.inventory.DeliveryStatus.LATE)
            group by r.deliveryStatus
            """)
    List<Object[]> deliveryStats(@Param("id") Long id);

    /** Phiếu đã nhập kho nhưng không có ngày hẹn giao, nên không tính được sớm / trễ. */
    @Query("""
            select count(r) from GoodsReceipt r
            where r.supplier.id = :id
              and r.status = com.hbsisms.feature.inventory.ReceiptStatus.COMPLETED
              and r.deliveryStatus is null
            """)
    long countCompletedWithoutDueDate(@Param("id") Long id);

    /** Tổng tiền đã mua: thực nhận × đơn giá của các phiếu đã nhập kho, phần dư nhập thêm theo giá riêng nếu có. */
    @Query("""
            select coalesce(sum(l.qtyReceived * l.unitPrice
                + coalesce((l.qtyReceived - l.qtyExpected) * (l.excessUnitPrice - l.unitPrice), 0)), 0) from GoodsReceiptLine l join l.receipt r
            where r.supplier.id = :id
              and r.status = com.hbsisms.feature.inventory.ReceiptStatus.COMPLETED
              and l.qtyReceived is not null and l.unitPrice is not null
            """)
    BigDecimal totalPurchased(@Param("id") Long id);

    /** Các dòng đã mua (có hàng về, có đơn giá), mới nhất trước — để tổng hợp giá theo nguyên liệu. */
    @Query("""
            select l from GoodsReceiptLine l join fetch l.receipt r join fetch l.rawMaterial m
            where r.supplier.id = :id
              and r.status = com.hbsisms.feature.inventory.ReceiptStatus.COMPLETED
              and l.qtyReceived > 0 and l.unitPrice is not null
            order by coalesce(r.completedAt, r.receivedAt) desc, r.id desc
            """)
    List<GoodsReceiptLine> purchasedLines(@Param("id") Long id);

    /** Mọi lần mua một nguyên liệu (mọi nhà cung cấp, phiếu đã nhập kho, có hàng về và đơn giá) — gợi ý NCC. */
    @Query("""
            select l from GoodsReceiptLine l join fetch l.receipt r join fetch r.supplier s join fetch l.rawMaterial m
            where m.id = :rawMaterialId
              and r.status = com.hbsisms.feature.inventory.ReceiptStatus.COMPLETED
              and l.qtyReceived > 0 and l.unitPrice is not null
            order by r.id desc
            """)
    List<GoodsReceiptLine> purchasedLinesOfMaterial(@Param("rawMaterialId") Long rawMaterialId);

    /** Dòng nguyên liệu của các phiếu đã nhập kho — tính tỷ lệ giao đủ số lượng, số lần giao thiếu / giao dư. */
    @Query("""
            select l from GoodsReceiptLine l join fetch l.receipt r
            where r.supplier.id = :id
              and r.status = com.hbsisms.feature.inventory.ReceiptStatus.COMPLETED
              and l.rawMaterial is not null and l.qtyExpected > 0 and l.qtyReceived is not null
            """)
    List<GoodsReceiptLine> completedRawLines(@Param("id") Long id);

    /** Phiếu hủy vì hàng không đạt hạn dùng: mỗi phiếu tính là một phiếu giao thiếu, không nhận được món nào. */
    @Query("select count(r) from GoodsReceipt r where r.supplier.id = :id and r.shelfLifeRejected = true")
    long countShelfLifeRejected(@Param("id") Long id);

    /** Mọi phiếu nhập (kể cả đã hủy) đang gắn với nhà cung cấp: còn phiếu thì không được xóa. */
    @Query("select count(r) from GoodsReceipt r where r.supplier.id = :id")
    long countAllReceipts(@Param("id") Long id);

    /** Id các nhà cung cấp (trong danh sách) đã có ít nhất một phiếu nhập, kể cả đã hủy. */
    @Query("select distinct r.supplier.id from GoodsReceipt r where r.supplier.id in :ids")
    List<Long> idsWithReceipts(@Param("ids") Collection<Long> ids);
}
