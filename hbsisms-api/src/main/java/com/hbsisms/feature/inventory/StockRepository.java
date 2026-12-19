package com.hbsisms.feature.inventory;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface StockRepository extends JpaRepository<Stock, Long> {

    boolean existsByLocation_Id(Long locationId);

    Optional<Stock> findByVariant_IdAndLot_IdAndLocation_Id(Long variantId, Long lotId, Long locationId);

    @Query("""
            select distinct s from Stock s
            join fetch s.lot
            join fetch s.location
            where s.variant.id = :variantId
            order by s.id desc
            """)
    List<Stock> findByVariantIdWithLotLocation(@Param("variantId") Long variantId);

    @Query("""
            select distinct s from Stock s
            join fetch s.variant v
            join fetch v.product
            join fetch s.lot
            join fetch s.location l
            join fetch l.warehouse
            """)
    List<Stock> findAllWithDetails();

    @Query("""
            select distinct s from Stock s
            join fetch s.variant v
            join fetch v.product
            join fetch s.lot
            join fetch s.location l
            join fetch l.warehouse
            where s.id = :id
            """)
    Optional<Stock> findWithDetailsById(@Param("id") Long id);

    /** Rows with sellable trays on lots whose HSD is before {@code today} (task 38 expire job). */
    @Query("""
            select distinct s from Stock s
            join fetch s.variant
            join fetch s.lot l
            join fetch s.location
            where l.expDate is not null
              and l.expDate < :today
              and s.qtyAvailable > 0
            """)
    List<Stock> findAvailablePastExpiry(@Param("today") java.time.LocalDate today);

    @Query("""
            select coalesce(sum(s.qtyAvailable + s.qtyHeld + s.qtyQuarantine + s.qtyExpired), 0)
            from Stock s
            where s.location.id = :locationId
            """)
    long sumQtyByLocationId(@Param("locationId") Long locationId);

    @Query("""
            select coalesce(sum(s.qtyAvailable + s.qtyHeld + s.qtyQuarantine + s.qtyExpired), 0)
            from Stock s
            where s.location.warehouse.id = :warehouseId
            """)
    long sumQtyByWarehouseId(@Param("warehouseId") Long warehouseId);

    /**
     * Atomic tray adjustment for available qty. Returns 0 if the row is missing or the
     * update would make {@code qty_available} negative — callers treat 0 as conflict.
     */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            update Stock s
            set s.qtyAvailable = s.qtyAvailable + :delta
            where s.id = :id and s.qtyAvailable + :delta >= 0
            """)
    int adjustQtyAvailable(@Param("id") Long id, @Param("delta") int delta);

    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            update Stock s
            set s.qtyHeld = s.qtyHeld + :delta
            where s.id = :id and s.qtyHeld + :delta >= 0
            """)
    int adjustQtyHeld(@Param("id") Long id, @Param("delta") int delta);

    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            update Stock s
            set s.qtyQuarantine = s.qtyQuarantine + :delta
            where s.id = :id and s.qtyQuarantine + :delta >= 0
            """)
    int adjustQtyQuarantine(@Param("id") Long id, @Param("delta") int delta);

    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            update Stock s
            set s.qtyExpired = s.qtyExpired + :delta
            where s.id = :id and s.qtyExpired + :delta >= 0
            """)
    int adjustQtyExpired(@Param("id") Long id, @Param("delta") int delta);

    /**
     * FEFO candidates: available &gt; 0, lot {@code expDate >= minExpDate} (ngày mốc + số ngày HSD
     * tối thiểu khi bán), location not quarantine zone.
     * Ordered by earliest {@code expDate} (nulls last), then stock id.
     *
     * Không dùng {@code distinct} + {@code ORDER BY CASE}: PostgreSQL yêu cầu biểu thức ORDER BY
     * nằm trong SELECT khi có DISTINCT. Lot/location là ManyToOne nên join fetch không nhân dòng.
     */
    @Query("""
            select s from Stock s
            join fetch s.lot l
            join fetch s.location loc
            where s.variant.id = :variantId
              and s.qtyAvailable > 0
              and (l.expDate is null or l.expDate >= :minExpDate)
              and (loc.zone is null
                   or (lower(loc.zone) not like '%quarantine%'
                       and lower(loc.zone) not like '%cach ly%'
                       and lower(loc.zone) not like '%cách ly%'
                       and lower(loc.zone) not like '%hàng trả%'
                       and lower(loc.zone) not like '%hang tra%'))
            order by l.expDate asc nulls last, s.id asc
            """)
    List<Stock> findFefoCandidates(
            @Param("variantId") Long variantId, @Param("minExpDate") java.time.LocalDate minExpDate);

    /**
     * Khay bán được có {@code expDate >= minExpDate} — hôm nay (bỏ lô quá hạn) hoặc hôm nay + số ngày
     * HSD tối thiểu (storefront).
     */
    @Query("""
            select coalesce(sum(s.qtyAvailable), 0)
            from Stock s
            where s.variant.id = :variantId
              and (s.lot.expDate is null or s.lot.expDate >= :minExpDate)
            """)
    long sumAvailableByVariantExcludingExpired(
            @Param("variantId") Long variantId, @Param("minExpDate") java.time.LocalDate minExpDate);

    /** Tổng khay khả dụng theo variant (dùng cho danh sách / chi tiết sản phẩm). */
    @Query("""
            select coalesce(sum(s.qtyAvailable), 0)
            from Stock s
            where s.variant.id = :variantId
            """)
    long sumQtyAvailableByVariantId(@Param("variantId") Long variantId);

    /** Tổng khay khả dụng mọi variant của một sản phẩm. */
    @Query("""
            select coalesce(sum(s.qtyAvailable), 0)
            from Stock s
            where s.variant.product.id = :productId
            """)
    long sumQtyAvailableByProductId(@Param("productId") Long productId);

    /** Stock rows for product detail lot list (aggregate in service by lotId). */
    @Query("""
            select distinct s from Stock s
            join fetch s.lot
            join fetch s.variant
            where s.variant.product.id = :productId
            """)
    List<Stock> findByProductIdWithLotVariant(@Param("productId") Long productId);
}
