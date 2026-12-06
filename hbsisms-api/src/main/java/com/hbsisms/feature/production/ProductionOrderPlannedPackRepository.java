package com.hbsisms.feature.production;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ProductionOrderPlannedPackRepository extends JpaRepository<ProductionOrderPlannedPack, Long> {

    List<ProductionOrderPlannedPack> findByProductionOrder_IdOrderBySortOrderAscIdAsc(Long productionOrderId);
}
