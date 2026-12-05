package com.hbsisms.feature.sales;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DeliveryFeeRuleRepository extends JpaRepository<DeliveryFeeRule, Long> {

    List<DeliveryFeeRule> findByActiveTrueOrderBySortOrderAscIdAsc();

    List<DeliveryFeeRule> findAllByOrderBySortOrderAscIdAsc();
}
