package com.hbsisms.feature.realtime;

import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Fan-out SSE sau khi transaction commit — FE invalidate không đọc state cũ.
 * Nếu publish ngoài transaction, Spring vẫn gọi listener ngay.
 */
@Component
public class RealtimeEventListener {

    private final SseHub hub;

    public RealtimeEventListener(SseHub hub) {
        this.hub = hub;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onRealtimeEvent(RealtimeEvent event) {
        switch (event.type()) {
            case NOTIFICATION -> hub.sendToUser(event.userId(), event);
            case ORDER_UPDATED, PAYMENT_UPDATED -> {
                hub.broadcastStaff(event);
                hub.sendToUser(event.customerUserId(), event);
            }
            case DELIVERY_UPDATED, PRODUCTION_UPDATED -> hub.broadcastStaff(event);
        }
    }
}
