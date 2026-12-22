package com.hbsisms.feature.inventory;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface StockAdjustRequestRepository extends JpaRepository<StockAdjustRequest, Long> {

    @Query("""
            select r from StockAdjustRequest r
            join fetch r.stock s
            join fetch s.variant
            join fetch s.lot
            join fetch s.location
            where r.id = :id
            """)
    Optional<StockAdjustRequest> findDetailedById(@Param("id") Long id);
}
