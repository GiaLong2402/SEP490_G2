package com.hbsisms.feature.sales.dto;

import com.hbsisms.common.text.Strings;
import com.hbsisms.feature.customer.CustomerAddress;
import com.hbsisms.feature.sales.Delivery;
import com.hbsisms.feature.sales.DeliveryFailureReason;
import com.hbsisms.feature.sales.DeliveryItem;
import com.hbsisms.feature.sales.DeliveryState;
import com.hbsisms.feature.sales.FulfillmentMethod;
import com.hbsisms.feature.sales.OrderState;
import com.hbsisms.feature.sales.SalesOrder;
import com.hbsisms.feature.sales.ShipAddressTexts;
import com.hbsisms.feature.sales.ShipperType;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

/** Một dòng màn Giao hàng — khớp FE {@code DeliveryListItem} (web nội bộ). */
public record DeliveryListItemResponse(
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
        String orderCode,
        OrderState orderState,
        String customerName,
        String recipientName,
        String recipientPhone,
        String addressText,
        int totalKhay,
        ShipperType shipperType,
        String shipperName,
        String carrierPhone,
        String driverName,
        String driverPhone,
        String driverLicensePlate,
        BigDecimal actualCost,
        DeliveryFailureReason failureReason,
        BigDecimal redeliveryFee,
        List<String> proofImageUrls,
        Long carrierStopId,
        String pickupStopName,
        String pickupStopAddressText,
        BigDecimal pickupStopDistanceKm) {

    /**
     * @param orderTotalKhay tổng khay của cả đơn — dùng khi đợt giao "Trọn đơn" không có danh sách hàng
     *     ({@code items} rỗng); {@code null} nếu không có.
     */
    public static DeliveryListItemResponse from(Delivery delivery, Integer orderTotalKhay) {
        SalesOrder order = delivery.getOrder();
        CustomerAddress address = delivery.getAddress();
        List<DeliveryItem> items = delivery.getItems();
        return new DeliveryListItemResponse(
                delivery.getId(),
                delivery.getCode(),
                order.getId(),
                delivery.getLegLabel(),
                delivery.getScheduledDate(),
                delivery.getTimeWindow(),
                delivery.getFulfillmentMethod(),
                address == null ? null : address.getId(),
                delivery.isInRadius(),
                delivery.getDistanceKm(),
                items,
                delivery.getState(),
                delivery.getStartedAt(),
                delivery.getDeliveredAt(),
                delivery.getNote(),
                order.getCode(),
                order.getState(),
                customerNameOf(order),
                recipientNameOf(delivery, order, address),
                recipientPhoneOf(delivery, order, address),
                addressTextOf(delivery, order, address),
                items.isEmpty() && orderTotalKhay != null ? orderTotalKhay : totalKhayOf(items),
                delivery.getShipperType(),
                shipperNameOf(delivery),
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
                delivery.getPickupStopDistanceKm());
    }

    static String shipperNameOf(Delivery delivery) {
        String name = Strings.trimToNull(delivery.getShipperName());
        if (name != null) {
            return name;
        }
        return Strings.trimToNull(delivery.getCarrier());
    }

    /** Giống danh sách đơn: tên snapshot trên đơn → tên khách hiện tại → "Khách vãng lai". */
    static String customerNameOf(SalesOrder order) {
        String snapshot = Strings.trimToNull(order.getCustomerName());
        if (snapshot != null) {
            return snapshot;
        }
        return order.getCustomer() == null ? "Khách vãng lai" : order.getCustomer().getName();
    }

    static String recipientNameOf(Delivery delivery, SalesOrder order, CustomerAddress address) {
        String fromDelivery = Strings.trimToNull(delivery.getRecipientName());
        if (fromDelivery != null) {
            return fromDelivery;
        }
        String fromOrder = Strings.trimToNull(order.getRecipientName());
        if (fromOrder != null) {
            return fromOrder;
        }
        return address == null ? null : Strings.trimToNull(address.getRecipientName());
    }

    static String recipientPhoneOf(Delivery delivery, SalesOrder order, CustomerAddress address) {
        String fromDelivery = Strings.trimToNull(delivery.getRecipientPhone());
        if (fromDelivery != null) {
            return fromDelivery;
        }
        String fromOrder = Strings.trimToNull(order.getRecipientPhone());
        if (fromOrder != null) {
            return fromOrder;
        }
        return address == null ? null : Strings.trimToNull(address.getPhone());
    }

    /** Snapshot trên chuyến / đơn → ghép từ địa chỉ khách (fallback). */
    static String addressTextOf(Delivery delivery, SalesOrder order, CustomerAddress address) {
        String fromDelivery = Strings.trimToNull(delivery.getAddressText());
        if (fromDelivery != null) {
            return fromDelivery;
        }
        String fromOrder = Strings.trimToNull(order.getShipAddressText());
        if (fromOrder != null) {
            return fromOrder;
        }
        return ShipAddressTexts.format(address);
    }

    static int totalKhayOf(List<DeliveryItem> items) {
        if (items == null) {
            return 0;
        }
        return items.stream().filter(Objects::nonNull).mapToInt(DeliveryItem::qtyKhay).sum();
    }
}
