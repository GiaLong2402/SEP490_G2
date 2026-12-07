package com.hbsisms.feature.sales;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ShippingCarrierRepository extends JpaRepository<ShippingCarrier, Long> {

    List<ShippingCarrier> findAllByOrderBySortOrderAscIdAsc();

    List<ShippingCarrier> findByActiveTrueOrderBySortOrderAscIdAsc();
}
