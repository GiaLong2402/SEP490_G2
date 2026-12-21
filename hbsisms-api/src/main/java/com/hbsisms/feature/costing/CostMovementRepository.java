package com.hbsisms.feature.costing;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CostMovementRepository extends JpaRepository<CostMovement, Long> {

    @Query(
            """
            select m from CostMovement m
            where m.itemType = :itemType
              and m.itemId = :itemId
              and m.movedAt >= :from
              and m.movedAt < :toExclusive
            order by m.movedAt desc, m.id desc
            """)
    List<CostMovement> findHistory(
            @Param("itemType") CostItemType itemType,
            @Param("itemId") Long itemId,
            @Param("from") Instant from,
            @Param("toExclusive") Instant toExclusive);

    Optional<CostMovement> findFirstByItemTypeAndItemIdOrderByMovedAtDescIdDesc(
            CostItemType itemType, Long itemId);
}
