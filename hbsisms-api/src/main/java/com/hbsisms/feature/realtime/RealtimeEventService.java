package com.hbsisms.feature.realtime;

import com.hbsisms.feature.customer.Customer;
import com.hbsisms.feature.sales.SalesOrder;
import com.hbsisms.feature.user.AppUser;
import org.hibernate.Hibernate;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

/**
 * Publish sự kiện realtime trong transaction đang mở; listener fan-out sau {@code AFTER_COMMIT}.
 */
@Service
public class RealtimeEventService {

    private final ApplicationEventPublisher events;

    public RealtimeEventService(ApplicationEventPublisher events) {
        this.events = events;
    }

    public void publish(RealtimeEvent event) {
        if (event == null || event.type() == null) {
            return;
        }
        events.publishEvent(event);
    }

    public void orderUpdated(SalesOrder order) {
        if (order == null || order.getId() == null) {
            return;
        }
        publish(RealtimeEvent.order(order.getId(), customerUserId(order)));
    }

    public void orderUpdated(Long orderId, Long customerUserId) {
        if (orderId == null) {
            return;
        }
        publish(RealtimeEvent.order(orderId, customerUserId));
    }

    public void paymentUpdated(Long paymentId, SalesOrder order) {
        if (paymentId == null) {
            return;
        }
        Long orderId = order == null ? null : order.getId();
        publish(RealtimeEvent.payment(paymentId, orderId, customerUserId(order)));
    }

    public void deliveryUpdated(Long deliveryId, Long orderId) {
        if (deliveryId == null) {
            return;
        }
        publish(RealtimeEvent.delivery(deliveryId, orderId));
    }

    public void productionUpdated(Long productionOrderId) {
        if (productionOrderId == null) {
            return;
        }
        publish(RealtimeEvent.production(productionOrderId));
    }

    public void notificationCreated(Long notificationId, AppUser user) {
        if (notificationId == null || user == null || user.getId() == null) {
            return;
        }
        publish(RealtimeEvent.notification(notificationId, user.getId()));
    }

    /**
     * Lấy user id khách để fan-out SSE. An toàn sau {@code clearAutomatically} (xuất kho HOLD→OUT):
     * không khởi tạo lazy proxy khi session đã clear — tránh 500 LazyInitializationException.
     */
    public static Long customerUserId(SalesOrder order) {
        if (order == null || !Hibernate.isInitialized(order)) {
            return null;
        }
        Customer customer = order.getCustomer();
        if (customer == null || !Hibernate.isInitialized(customer)) {
            return null;
        }
        AppUser account = customer.getAccountUser();
        if (account == null || !Hibernate.isInitialized(account)) {
            return null;
        }
        return account.getId();
    }
}
