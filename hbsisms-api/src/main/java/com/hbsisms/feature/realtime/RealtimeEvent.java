package com.hbsisms.feature.realtime;

/**
 * Payload SSE nhỏ. {@code customerUserId} dùng để fan-out tới kênh khách (account user của
 * customer trên đơn); {@code userId} dùng cho {@link RealtimeEventType#NOTIFICATION}.
 */
public record RealtimeEvent(
        RealtimeEventType type, Long id, Long orderId, Long userId, Long customerUserId) {

    public static RealtimeEvent of(RealtimeEventType type, Long id) {
        return new RealtimeEvent(type, id, null, null, null);
    }

    public static RealtimeEvent order(Long orderId, Long customerUserId) {
        return new RealtimeEvent(RealtimeEventType.ORDER_UPDATED, orderId, orderId, null, customerUserId);
    }

    public static RealtimeEvent payment(Long paymentId, Long orderId, Long customerUserId) {
        return new RealtimeEvent(RealtimeEventType.PAYMENT_UPDATED, paymentId, orderId, null, customerUserId);
    }

    public static RealtimeEvent notification(Long notificationId, Long userId) {
        return new RealtimeEvent(RealtimeEventType.NOTIFICATION, notificationId, null, userId, null);
    }

    public static RealtimeEvent delivery(Long deliveryId, Long orderId) {
        return new RealtimeEvent(RealtimeEventType.DELIVERY_UPDATED, deliveryId, orderId, null, null);
    }

    public static RealtimeEvent production(Long productionOrderId) {
        return new RealtimeEvent(RealtimeEventType.PRODUCTION_UPDATED, productionOrderId, null, null, null);
    }
}
