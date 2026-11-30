package com.hbsisms.feature.costing;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ProductionOverheadMonthRepository extends JpaRepository<ProductionOverheadMonth, Long> {

    Optional<ProductionOverheadMonth> findByYearMonth(String yearMonth);

    @Query(
            """
            select m from ProductionOverheadMonth m
            left join fetch m.lines
            where m.yearMonth = :yearMonth
            """)
    Optional<ProductionOverheadMonth> findWithLinesByYearMonth(@Param("yearMonth") String yearMonth);

    @Query(
            """
            select distinct m from ProductionOverheadMonth m
            left join fetch m.lines
            """)
    List<ProductionOverheadMonth> findAllWithLines();

    @Query(
            """
            select distinct m from ProductionOverheadMonth m
            left join fetch m.lines
            where m.yearMonth >= :fromYm and m.yearMonth <= :toYm
            """)
    List<ProductionOverheadMonth> findWithLinesBetween(
            @Param("fromYm") String fromYm, @Param("toYm") String toYm);
}
