package com.hbsisms.feature.inventory;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface StocktakeCountHistoryRepository extends JpaRepository<StocktakeCountHistory, Long> {

    @Query(
            """
            select h from StocktakeCountHistory h
            left join fetch h.recordedBy
            where h.stocktake.id = :stocktakeId
            order by h.roundNo asc, h.lineId asc
            """)
    List<StocktakeCountHistory> findByStocktake_IdOrderByRoundNoAscLineIdAsc(
            @Param("stocktakeId") Long stocktakeId);

    @Query("select coalesce(max(h.roundNo), 0) from StocktakeCountHistory h where h.stocktake.id = :stocktakeId")
    int findMaxRound(@Param("stocktakeId") Long stocktakeId);
}
