package com.hbsisms.feature.sales.dto;

import com.hbsisms.feature.sales.ShippingCarrierDriver;

public record ShippingCarrierDriverResponse(Long id, Long carrierId, String name, String phone, String licensePlate) {

    public static ShippingCarrierDriverResponse from(ShippingCarrierDriver driver) {
        return new ShippingCarrierDriverResponse(
                driver.getId(),
                driver.getCarrier().getId(),
                driver.getName(),
                driver.getPhone(),
                driver.getLicensePlate());
    }
}
