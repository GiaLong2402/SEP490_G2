package com.hbsisms.feature.sales;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ShippingCarrierDriverRepository extends JpaRepository<ShippingCarrierDriver, Long> {

    List<ShippingCarrierDriver> findByCarrier_IdOrderByIdAsc(Long carrierId);

    Optional<ShippingCarrierDriver> findByIdAndCarrier_Id(Long id, Long carrierId);

    Optional<ShippingCarrierDriver> findFirstByCarrier_IdAndPhone(Long carrierId, String phone);
}
