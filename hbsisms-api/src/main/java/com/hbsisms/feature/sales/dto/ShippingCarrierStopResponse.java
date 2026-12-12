package com.hbsisms.feature.sales.dto;

import com.hbsisms.feature.sales.ShippingCarrierStop;
import java.math.BigDecimal;

public record ShippingCarrierStopResponse(
        Long id,
        Long carrierId,
        String name,
        String addressText,
        BigDecimal latitude,
        BigDecimal longitude,
        boolean active,
        int sortOrder) {

    public static ShippingCarrierStopResponse from(ShippingCarrierStop stop) {
        return new ShippingCarrierStopResponse(
                stop.getId(),
                stop.getCarrier().getId(),
                stop.getName(),
                stop.getAddressText(),
                stop.getLatitude(),
                stop.getLongitude(),
                stop.isActive(),
                stop.getSortOrder());
    }
}
