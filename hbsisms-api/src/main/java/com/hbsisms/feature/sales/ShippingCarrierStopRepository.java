package com.hbsisms.feature.sales;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ShippingCarrierStopRepository extends JpaRepository<ShippingCarrierStop, Long> {

    List<ShippingCarrierStop> findByCarrier_IdOrderBySortOrderAscIdAsc(Long carrierId);

    List<ShippingCarrierStop> findByCarrier_ActiveTrueAndActiveTrueOrderByCarrier_SortOrderAscIdAsc();

    Optional<ShippingCarrierStop> findByIdAndCarrier_Id(Long id, Long carrierId);

    long countByCarrier_Id(Long carrierId);
}
