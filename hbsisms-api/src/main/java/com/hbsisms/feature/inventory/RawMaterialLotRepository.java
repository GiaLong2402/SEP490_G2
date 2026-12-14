package com.hbsisms.feature.inventory;

import jakarta.persistence.LockModeType;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RawMaterialLotRepository extends JpaRepository<RawMaterialLot, Long> {

    boolean existsByRawMaterial_IdAndLotCodeIgnoreCase(Long rawMaterialId, String lotCode);

    /** Các mã lô đã dùng của một nguyên liệu có cùng phần đầu, ví dụ {@code NVL-261214-}. */
    @Query("select upper(l.lotCode) from RawMaterialLot l where l.rawMaterial.id = :rawMaterialId and upper(l.lotCode) like concat(:prefix, '%')")
    List<String> findLotCodesStartingWith(@Param("rawMaterialId") Long rawMaterialId, @Param("prefix") String prefix);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select l from RawMaterialLot l where l.id = :id")
    Optional<RawMaterialLot> findByIdForUpdate(@Param("id") Long id);

    /**
     * Lô của 1 NVL theo thứ tự FEFO: HSD gần nhất trước (lô không có HSD xếp cuối), cùng HSD thì nhập trước.
     * Dòng 50 (xuất NVL cho xưởng) dùng đúng thứ tự này.
     */
    @EntityGraph(attributePaths = "receipt")
    @Query("""
            select l from RawMaterialLot l
            where l.rawMaterial.id = :rawMaterialId
              and (:availableOnly = false or l.qtyRemaining > 0)
            order by case when l.expDate is null then 1 else 0 end, l.expDate, l.receivedAt, l.id
            """)
    List<RawMaterialLot> findFefo(
            @Param("rawMaterialId") Long rawMaterialId, @Param("availableOnly") boolean availableOnly);

    /**
     * FEFO chỉ lô còn dùng được: còn tồn và chưa hết hạn ({@code expDate} null hoặc ≥ today).
     * Dùng khi lập / duyệt lệnh sản xuất (Inter1 #48–49).
     */
    @EntityGraph(attributePaths = "receipt")
    @Query("""
            select l from RawMaterialLot l
            where l.rawMaterial.id = :rawMaterialId
              and l.qtyRemaining > 0
              and (l.expDate is null or l.expDate >= :today)
            order by case when l.expDate is null then 1 else 0 end, l.expDate, l.receivedAt, l.id
            """)
    List<RawMaterialLot> findFefoUsable(
            @Param("rawMaterialId") Long rawMaterialId, @Param("today") LocalDate today);

    /** Các lô sinh ra từ một phiếu nhập, theo thứ tự nhập. */
    List<RawMaterialLot> findByReceipt_IdOrderByIdAsc(Long receiptId);

    @Query("select coalesce(sum(l.qtyRemaining), 0) from RawMaterialLot l where l.rawMaterial.id = :rawMaterialId")
    BigDecimal sumRemaining(@Param("rawMaterialId") Long rawMaterialId);

    /** Lô còn tồn — dùng UI/truy xuất; BQ vốn không dùng cái này (xem {@link #findAllUsableRemaining}). */
    @EntityGraph(attributePaths = "rawMaterial")
    @Query("select l from RawMaterialLot l where l.qtyRemaining > 0")
    List<RawMaterialLot> findAllWithRemaining();

    /** Lô còn tồn và còn hạn (hoặc không có HSD) — nguồn sự thật cho BQ NVL. */
    @EntityGraph(attributePaths = "rawMaterial")
    @Query("""
            select l from RawMaterialLot l
            where l.qtyRemaining > 0
              and (l.expDate is null or l.expDate >= :today)
            """)
    List<RawMaterialLot> findAllUsableRemaining(@Param("today") LocalDate today);

    /** Tổng tồn còn dùng được (bỏ lô đã hết hạn). */
    @Query("""
            select coalesce(sum(l.qtyRemaining), 0) from RawMaterialLot l
            where l.rawMaterial.id = :rawMaterialId
              and (l.expDate is null or l.expDate >= :today)
            """)
    BigDecimal sumUsableRemaining(
            @Param("rawMaterialId") Long rawMaterialId, @Param("today") LocalDate today);

    /** Tổng tồn còn lại trên lô đã hết hạn (để cảnh báo UI). */
    @Query("""
            select coalesce(sum(l.qtyRemaining), 0) from RawMaterialLot l
            where l.rawMaterial.id = :rawMaterialId
              and l.expDate is not null and l.expDate < :today
            """)
    BigDecimal sumExpiredRemaining(
            @Param("rawMaterialId") Long rawMaterialId, @Param("today") LocalDate today);
}
