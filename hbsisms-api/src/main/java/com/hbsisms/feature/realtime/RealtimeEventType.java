package com.hbsisms.feature.realtime;

/** Sự kiện SSE hẹp — FE chỉ invalidate/reload theo type. */
public enum RealtimeEventType {
    ORDER_UPDATED,
    PAYMENT_UPDATED,
    NOTIFICATION,
    DELIVERY_UPDATED,
    PRODUCTION_UPDATED
}
