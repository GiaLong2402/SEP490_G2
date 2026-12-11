package com.hbsisms.feature.sales.dto;

import com.hbsisms.feature.sales.ShippingCarrier;
import com.hbsisms.feature.sales.ShippingCarrierStop;
import java.util.List;

public record ShippingCarrierResponse(
        Long id,
        String name,
        String route,
        String phone,
        String note,
        boolean active,
        int sortOrder,
        String displayName,
        List<ShippingCarrierStopResponse> stops) {

    public static ShippingCarrierResponse from(ShippingCarrier carrier) {
        return from(carrier, List.of());
    }

    public static ShippingCarrierResponse from(ShippingCarrier carrier, List<ShippingCarrierStop> stops) {
        List<ShippingCarrierStopResponse> stopDtos = stops == null
                ? List.of()
                : stops.stream().map(ShippingCarrierStopResponse::from).toList();
        return new ShippingCarrierResponse(
                carrier.getId(),
                carrier.getName(),
                carrier.getRoute(),
                carrier.getPhone(),
                carrier.getNote(),
                carrier.isActive(),
                carrier.getSortOrder(),
                carrier.displayName(),
                stopDtos);
    }
}
