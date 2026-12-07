package com.hbsisms.feature.sales.dto;

import com.hbsisms.feature.sales.ShippingCarrier;

public record ShippingCarrierResponse(
        Long id,
        String name,
        String route,
        String phone,
        String note,
        boolean active,
        int sortOrder,
        String displayName) {

    public static ShippingCarrierResponse from(ShippingCarrier carrier) {
        return new ShippingCarrierResponse(
                carrier.getId(),
                carrier.getName(),
                carrier.getRoute(),
                carrier.getPhone(),
                carrier.getNote(),
                carrier.isActive(),
                carrier.getSortOrder(),
                carrier.displayName());
    }
}
