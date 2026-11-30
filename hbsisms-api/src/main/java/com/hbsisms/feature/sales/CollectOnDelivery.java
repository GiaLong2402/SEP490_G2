package com.hbsisms.feature.sales;

import com.hbsisms.feature.payment.PaymentMethod;

/**
 * COD legacy (thu khi giao): cho chuẩn bị khi chưa paid; bắt buộc thu đủ trước khi Đã giao.
 *
 * <p>Đơn sale mới không còn COD — không map {@code cash + shop_delivery} → COD.
 * {@code COD + pickup} → {@link PaymentMethod#CASH} khi đọc/sửa đơn cũ.
 */
public final class CollectOnDelivery {

    private CollectOnDelivery() {}

    /**
     * Chuẩn hóa khi tạo/sửa: không tạo COD mới từ cash+shop.
     * Chỉ đổi COD + pickup → tiền mặt (đơn legacy).
     */
    public static PaymentMethod normalize(PaymentMethod method, FulfillmentMethod fulfillment) {
        if (method == PaymentMethod.COD && fulfillment == FulfillmentMethod.PICKUP) {
            return PaymentMethod.CASH;
        }
        return method;
    }

    /** Chỉ đơn có {@code paymentMethod=COD} (không phải pickup) — không coi cash+shop là COD. */
    public static boolean matches(PaymentMethod method, FulfillmentMethod fulfillment) {
        return method == PaymentMethod.COD && fulfillment != FulfillmentMethod.PICKUP;
    }

    public static boolean matches(SalesOrder order) {
        return matches(order.getPaymentMethod(), order.getFulfillmentMethod());
    }
}
