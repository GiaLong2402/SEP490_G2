package com.hbsisms.feature.sales;

import java.util.List;
import java.util.Set;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ShippingCarrierRepository extends JpaRepository<ShippingCarrier, Long> {

    List<ShippingCarrier> findAllByOrderBySortOrderAscIdAsc();

    /**
     * Id các nhà xe đã có chuyến giao. Chuyến cũ chưa lưu carrierId thì dò theo điểm dừng hoặc tên hiển thị đã chụp lại.
     */
    @Query(
            """
            select c.id from ShippingCarrier c
            where exists (
              select d.id from Delivery d
              where d.carrierId = c.id
                 or (d.carrierId is null
                     and d.shipperType = com.hbsisms.feature.sales.ShipperType.CARRIER
                     and (d.carrierStopId in (select s.id from ShippingCarrierStop s where s.carrier.id = c.id)
                          or d.shipperName = c.name
                          or d.shipperName = concat(c.name, ' (', c.route, ')'))))
            """)
    Set<Long> findIdsWithDeliveries();

    List<ShippingCarrier> findByActiveTrueOrderBySortOrderAscIdAsc();
}
