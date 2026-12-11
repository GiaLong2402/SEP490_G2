package com.hbsisms.feature.sales;

import com.hbsisms.feature.realtime.RealtimeEventService;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Sau khi giao đủ ({@link OrderState#DELIVERED}), nếu khách không bấm xác nhận nhận hàng
 * trong 24 giờ thì hệ thống tự {@link OrderState#COMPLETED} (khớp chính sách giao hàng).
 */
@Service
public class ReceiptConfirmExpireService {

    private static final Logger log = LoggerFactory.getLogger(ReceiptConfirmExpireService.class);

    /** Khớp chữ trên chính sách cửa hàng (#giao-hang). */
    static final Duration RECEIPT_CONFIRM_TIMEOUT = Duration.ofHours(24);

    private final SalesOrderRepository salesOrderRepository;
    private final OrderEventRepository orderEventRepository;
    private final Clock clock;
    private RealtimeEventService realtimeEvents;

    public ReceiptConfirmExpireService(
            SalesOrderRepository salesOrderRepository,
            OrderEventRepository orderEventRepository,
            Clock clock) {
        this.salesOrderRepository = salesOrderRepository;
        this.orderEventRepository = orderEventRepository;
        this.clock = clock;
    }

    @Autowired(required = false)
    void setRealtimeEventService(RealtimeEventService realtimeEvents) {
        this.realtimeEvents = realtimeEvents;
    }

    @Transactional
    public int run() {
        Instant cutoff = Instant.now(clock).minus(RECEIPT_CONFIRM_TIMEOUT);
        List<SalesOrder> candidates = salesOrderRepository.findDeliveredAwaitingReceiptPast(cutoff);
        int completed = 0;
        for (SalesOrder header : candidates) {
            if (completeIfStillDelivered(header.getId())) {
                completed++;
            }
        }
        if (completed > 0) {
            log.info("Receipt-confirm expire job auto-completed {} order(s)", completed);
        }
        return completed;
    }

    private boolean completeIfStillDelivered(Long orderId) {
        salesOrderRepository.findByIdForUpdate(orderId);
        SalesOrder order = salesOrderRepository.findById(orderId).orElse(null);
        if (order == null || order.getState() != OrderState.DELIVERED) {
            return false;
        }
        order.setState(OrderState.COMPLETED);
        salesOrderRepository.save(order);

        OrderEvent event = new OrderEvent();
        event.setOrder(order);
        event.setEventType("completed");
        event.setDescription("Hệ thống tự hoàn tất sau 24 giờ không xác nhận nhận hàng");
        orderEventRepository.save(event);

        if (realtimeEvents != null) {
            realtimeEvents.orderUpdated(order);
        }
        return true;
    }
}
