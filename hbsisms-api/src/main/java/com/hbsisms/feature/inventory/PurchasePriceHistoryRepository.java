package com.hbsisms.feature.inventory;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PurchasePriceHistoryRepository extends JpaRepository<PurchasePriceHistory, Long> {

    List<PurchasePriceHistory> findByRawMaterial_IdOrderByEffectiveFromDescIdDesc(Long rawMaterialId);

    Optional<PurchasePriceHistory> findFirstByRawMaterial_IdAndEffectiveToIsNullOrderByEffectiveFromDesc(
            Long rawMaterialId);

    @Query(
            """
            select h from PurchasePriceHistory h
            where h.rawMaterial.id = :rawMaterialId
              and h.effectiveFrom <= :asOf
              and (h.effectiveTo is null or h.effectiveTo >= :asOf)
            order by h.effectiveFrom desc, h.id desc
            """)
    List<PurchasePriceHistory> findCoveringAsOf(
            @Param("rawMaterialId") Long rawMaterialId, @Param("asOf") LocalDate asOf);
}
