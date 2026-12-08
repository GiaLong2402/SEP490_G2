package com.hbsisms.feature.sales;

import com.hbsisms.common.text.Strings;
import com.hbsisms.feature.customer.CustomerAddress;
import com.hbsisms.feature.sales.dto.ShippingQuoteResponse;
import java.math.BigDecimal;
import java.math.RoundingMode;

/** Áp snapshot địa chỉ / phí giao lên đơn và chuyến. */
public final class ShippingSnapshots {

    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);

    private ShippingSnapshots() {}

    public static void applyOrderPickup(SalesOrder order) {
        order.setRecipientName(null);
        order.setRecipientPhone(null);
        order.setShipAddressText(null);
        order.setShipLat(null);
        order.setShipLng(null);
        order.setDistanceKm(null);
        order.setDistanceEstimated(false);
        order.setDeliveryHandler(null);
        order.setShippingFee(ZERO);
        order.setShippingFeePayer(ShippingFeePayer.CUSTOMER);
        order.setShippingFeeWaived(ZERO);
        order.setShippingFeeOverrideReason(null);
    }

    public static void applyOrderDelivery(
            SalesOrder order,
            CustomerAddress address,
            ShippingQuoteResponse quote,
            BigDecimal shippingFee,
            String overrideReason) {
        if (address != null) {
            order.setRecipientName(Strings.trimToNull(address.getRecipientName()));
            order.setRecipientPhone(Strings.trimToNull(address.getPhone()));
            order.setShipAddressText(ShipAddressTexts.format(address));
            order.setShipLat(address.getLatitude());
            order.setShipLng(address.getLongitude());
        }
        if (quote != null) {
            order.setDistanceKm(quote.distanceKm());
            order.setDistanceEstimated(quote.distanceEstimated());
            order.setDeliveryHandler(quote.handler());
            order.setShippingFeeWaived(quote.waivedAmount() == null ? ZERO : quote.waivedAmount());
            order.setShippingFeePayer(quote.payer() == null ? ShippingFeePayer.CUSTOMER : quote.payer());
        } else if (address != null) {
            order.setDistanceKm(address.getDistanceKm());
            order.setDistanceEstimated(true);
            order.setShippingFeeWaived(ZERO);
            order.setShippingFeePayer(ShippingFeePayer.CUSTOMER);
        }
        order.setShippingFee(shippingFee == null ? ZERO : shippingFee.setScale(2, RoundingMode.HALF_UP));
        order.setShippingFeeOverrideReason(Strings.trimToNull(overrideReason));
        if (Strings.trimToNull(overrideReason) != null) {
            order.setShippingFeePayer(ShippingFeePayer.CUSTOMER);
            order.setShippingFeeWaived(ZERO);
        }
    }

    public static void applyDelivery(Delivery delivery, SalesOrder order, CustomerAddress address) {
        if (order != null
                && (Strings.trimToNull(order.getRecipientName()) != null
                        || Strings.trimToNull(order.getShipAddressText()) != null)) {
            delivery.setRecipientName(order.getRecipientName());
            delivery.setRecipientPhone(order.getRecipientPhone());
            delivery.setAddressText(order.getShipAddressText());
            if (order.getDistanceKm() != null) {
                delivery.setDistanceKm(order.getDistanceKm());
            }
            return;
        }
        if (address != null) {
            delivery.setRecipientName(Strings.trimToNull(address.getRecipientName()));
            delivery.setRecipientPhone(Strings.trimToNull(address.getPhone()));
            delivery.setAddressText(ShipAddressTexts.format(address));
            delivery.setDistanceKm(address.getDistanceKm());
            delivery.setInRadius(address.isInDeliveryRadius());
        }
    }
}
