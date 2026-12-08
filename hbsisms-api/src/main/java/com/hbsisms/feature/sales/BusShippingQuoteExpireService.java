package com.hbsisms.feature.sales;

import com.hbsisms.feature.payment.PaymentStatus;
import com.hbsisms.feature.realtime.RealtimeEventService;
import com.hbsisms.feature.system.CustomerOrderNotifier;
import java.time.Clock;
import java.time.Instant;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Hết hạn báo giá cước nhà xe, nhả hold và báo khách. */
@Service
public class BusShippingQuoteExpireService {

    private final SalesOrderRepository salesOrderRepository;
    private final OrderAllocationService orderAllocationService;
    private final OrderEventRepository orderEventRepository;
    private final CustomerOrderNotifier customerOrderNotifier;
    private final Clock clock;
    private RealtimeEventService realtimeEvents;

    public BusShippingQuoteExpireService(
            SalesOrderRepository salesOrderRepository,
            OrderAllocationService orderAllocationService,
            OrderEventRepository orderEventRepository,
            CustomerOrderNotifier customerOrderNotifier,
            Clock clock) {
        this.salesOrderRepository = salesOrderRepository;
        this.orderAllocationService = orderAllocationService;
        this.orderEventRepository = orderEventRepository;
        this.customerOrderNotifier = customerOrderNotifier;
        this.clock = clock;
    }

    @Autowired
    void setRealtimeEventService(RealtimeEventService realtimeEvents) {
        this.realtimeEvents = realtimeEvents;
    }

    @Transactional
    public int expireOverdueQuotes() {
        Instant now = Instant.now(clock);
        int expired = 0;
        for (SalesOrder candidate : salesOrderRepository.findExpiredShippingQuotes(now)) {
            salesOrderRepository.findByIdForUpdate(candidate.getId());
            SalesOrder order = salesOrderRepository
                    .findWithDetailsById(candidate.getId())
                    .orElse(null);
            if (order == null
                    || order.getState() != OrderState.SHIPPING_QUOTED
                    || order.getShippingQuoteExpiresAt() == null
                    || !order.getShippingQuoteExpiresAt().isBefore(now)) {
                continue;
            }

            orderAllocationService.releaseForOrder(
                    order, null, "Hết hạn phản hồi báo giá cước nhà xe");
            SalesOrder fresh = salesOrderRepository
                    .findWithDetailsById(order.getId())
                    .orElse(order);
            fresh.setState(OrderState.EXPIRED);
            fresh.setPaymentStatus(PaymentStatus.UNPAID);
            fresh.setHoldExpiresAt(null);
            salesOrderRepository.save(fresh);

            OrderEvent event = new OrderEvent();
            event.setOrder(fresh);
            event.setEventType("shipping_quote_expired");
            event.setDescription("Hết hạn phản hồi báo giá cước nhà xe — giải phóng hold");
            orderEventRepository.save(event);
            customerOrderNotifier.notify(
                    fresh,
                    "shipping-quote-expired",
                    "Báo giá cước đã hết hạn",
                    "Báo giá cước đơn #" + fresh.getCode() + " đã hết hạn; hàng giữ đã được giải phóng.");
            if (realtimeEvents != null) {
                realtimeEvents.orderUpdated(fresh);
            }
            expired++;
        }
        return expired;
    }
}
