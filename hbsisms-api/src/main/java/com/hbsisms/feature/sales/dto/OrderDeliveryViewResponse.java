package com.hbsisms.feature.sales.dto;

import com.hbsisms.feature.sales.Delivery;
import com.hbsisms.feature.sales.DeliveryItem;
import com.hbsisms.feature.sales.DeliveryState;
import com.hbsisms.feature.sales.FulfillmentMethod;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** Matches FE {@code OrderDeliveryView}. */
public record OrderDeliveryViewResponse(
        Long id,
        String code,
        Long orderId,
        String legLabel,
        LocalDate scheduledDate,
        String timeWindow,
        FulfillmentMethod fulfillmentMethod,
        Long addressId,
        boolean inRadius,
        BigDecimal distanceKm,
        List<DeliveryItem> items,
        DeliveryState state,
        Instant startedAt,
        Instant deliveredAt,
        String note,
        String recipientName,
        String recipientPhone,
        String addressText,
        com.hbsisms.feature.sales.ShipperType shipperType,
        String shipperName,
        String carrierPhone,
        String driverName,
        String driverPhone,
        String driverLicensePlate,
        BigDecimal actualCost,
        com.hbsisms.feature.sales.DeliveryFailureReason failureReason,
        BigDecimal redeliveryFee,
        List<String> proofImageUrls,
        Long carrierStopId,
        String pickupStopName,
        String pickupStopAddressText,
        BigDecimal pickupStopLat,
        BigDecimal pickupStopLng,
        BigDecimal pickupStopDistanceKm) {

    public static OrderDeliveryViewResponse from(Delivery delivery) {
        var order = delivery.getOrder();
        var address = delivery.getAddress();
        String recipientName = delivery.getRecipientName();
        String recipientPhone = delivery.getRecipientPhone();
        String addressText = delivery.getAddressText();
        if (recipientName == null && order != null) {
            recipientName = order.getRecipientName();
        }
        if (recipientPhone == null && order != null) {
            recipientPhone = order.getRecipientPhone();
        }
        if (addressText == null && order != null) {
            addressText = order.getShipAddressText();
        }
        if (recipientName == null && address != null) {
            recipientName = address.getRecipientName();
        }
        if (recipientPhone == null && address != null) {
            recipientPhone = address.getPhone();
        }
        if (addressText == null) {
            addressText = com.hbsisms.feature.sales.ShipAddressTexts.format(address);
        }
        String shipperName = delivery.getShipperName();
        if (shipperName == null || shipperName.isBlank()) {
            shipperName = delivery.getCarrier();
        }
        return new OrderDeliveryViewResponse(
                delivery.getId(),
                delivery.getCode(),
                delivery.getOrder().getId(),
                delivery.getLegLabel(),
                delivery.getScheduledDate(),
                delivery.getTimeWindow(),
                delivery.getFulfillmentMethod(),
                address == null ? null : address.getId(),
                delivery.isInRadius(),
                delivery.getDistanceKm(),
                delivery.getItems(),
                delivery.getState(),
                delivery.getStartedAt(),
                delivery.getDeliveredAt(),
                delivery.getNote(),
                recipientName,
                recipientPhone,
                addressText,
                delivery.getShipperType(),
                shipperName,
                delivery.getCarrierPhone(),
                delivery.getDriverName(),
                delivery.getDriverPhone(),
                delivery.getDriverLicensePlate(),
                delivery.getActualCost(),
                delivery.getFailureReason(),
                delivery.getRedeliveryFee(),
                delivery.getProofImageUrls(),
                delivery.getCarrierStopId(),
                delivery.getPickupStopName(),
                delivery.getPickupStopAddressText(),
                delivery.getPickupStopLat(),
                delivery.getPickupStopLng(),
                delivery.getPickupStopDistanceKm());
    }
}
