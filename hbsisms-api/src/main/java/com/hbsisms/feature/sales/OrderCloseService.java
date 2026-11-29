package com.hbsisms.feature.sales;

import com.hbsisms.feature.payment.PayDirection;
import com.hbsisms.feature.payment.Payment;
import com.hbsisms.feature.payment.PaymentRepository;
import com.hbsisms.feature.payment.PaymentStatus;
import com.hbsisms.feature.payment.PayTxnStatus;
import com.hbsisms.feature.payment.payos.PayosLinkCanceller;
import com.hbsisms.feature.user.AppUser;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Hủy đơn sau giao thất bại (một lần giao) — không dùng {@code cancelOrderInternal} (chặn TO_SHIP).
 * Idempotent: đã cancelled/completed/expired thì bỏ qua.
 */
@Service
public class OrderCloseService {

    private final SalesOrderRepository salesOrderRepository;
    private final DeliveryRepository deliveryRepository;
    private final SalesReturnRepository salesReturnRepository;
    private final OrderEventRepository orderEventRepository;
    private final PaymentRepository paymentRepository;
    private final PayosLinkCanceller payosLinkCanceller;

    public OrderCloseService(
            SalesOrderRepository salesOrderRepository,
            DeliveryRepository deliveryRepository,
            SalesReturnRepository salesReturnRepository,
            OrderEventRepository orderEventRepository,
            PaymentRepository paymentRepository,
            PayosLinkCanceller payosLinkCanceller) {
        this.salesOrderRepository = salesOrderRepository;
        this.deliveryRepository = deliveryRepository;
        this.salesReturnRepository = salesReturnRepository;
        this.orderEventRepository = orderEventRepository;
        this.paymentRepository = paymentRepository;
        this.payosLinkCanceller = payosLinkCanceller;
    }

    /**
     * Hủy đơn sau giao thất bại / nhận về: Giữ hàng → none; đã thu → refund_pending; chưa thu → unpaid.
     */
    @Transactional
    public void cancelAfterFailedDelivery(SalesOrder source, AppUser actor, String reason) {
        Long orderId = source == null ? null : source.getId();
        if (orderId == null) {
            return;
        }
        SalesOrder order = salesOrderRepository.findWithDetailsById(orderId).orElse(source);
        OrderState state = order.getState();
        if (state == OrderState.CANCELLED || state == OrderState.COMPLETED || state == OrderState.EXPIRED) {
            return;
        }

        boolean hadPaid = order.getPaymentStatus() == PaymentStatus.PAID
                || order.getPaymentStatus() == PaymentStatus.PARTIAL;

        order.setAllocationStatus(AllocationStatus.NONE);
        order.setHoldExpiresAt(null);
        order.setState(OrderState.CANCELLED);
        if (hadPaid) {
            order.setPaymentStatus(PaymentStatus.REFUND_PENDING);
            markPaymentsNeedRefund(order);
        } else {
            order.setPaymentStatus(PaymentStatus.UNPAID);
        }

        payosLinkCanceller.cancelPendingLinks(order, "Hủy sau giao thất bại / nhận hàng về");
        addEvent(
                order,
                "cancelled",
                (hadPaid
                        ? "Hủy sau " + reason + " (đã thu tiền — chờ hoàn tiền)"
                        : "Hủy sau " + reason),
                actor);
        salesOrderRepository.save(order);
    }

    /**
     * Self-heal: đơn còn Chờ giao / Giao một phần nhưng đã có chuyến thất bại hoặc phiếu nhận về
     * gắn delivery → hủy.
     */
    @Transactional
    public void reconcileIfStuckAfterFailedDelivery(Long orderId) {
        if (orderId == null) {
            return;
        }
        SalesOrder order = salesOrderRepository.findWithDetailsById(orderId).orElse(null);
        if (order == null) {
            return;
        }
        OrderState state = order.getState();
        if (state != OrderState.TO_SHIP && state != OrderState.PARTIAL) {
            return;
        }

        List<Delivery> deliveries = deliveryRepository.findByOrder_IdOrderByIdAsc(orderId);
        boolean hasFailed = deliveries.stream().anyMatch(d -> d.getState() == DeliveryState.FAILED);
        boolean hasReceiveBack = salesReturnRepository.findByOrder_IdOrderByCreatedAtDesc(orderId).stream()
                .anyMatch(r -> r.getDelivery() != null && r.getStatus() != ReturnStatus.REJECTED);
        if (!hasFailed && !hasReceiveBack) {
            return;
        }

        cancelAfterFailedDelivery(order, null, "đối soát giao thất bại (đơn kẹt)");
    }

    private void markPaymentsNeedRefund(SalesOrder order) {
        for (Payment payment : paymentRepository.findByOrder_IdOrderByPaidAtAscIdAsc(order.getId())) {
            if (payment.getDirection() != PayDirection.IN || payment.getStatus() != PayTxnStatus.SUCCESS) {
                continue;
            }
            Map<String, Object> raw = payment.getRawPayload() == null
                    ? new HashMap<>()
                    : new HashMap<>(payment.getRawPayload());
            raw.put("needsRefund", true);
            payment.setRawPayload(raw);
            paymentRepository.save(payment);
        }
    }

    private void addEvent(SalesOrder order, String type, String description, AppUser actor) {
        OrderEvent event = new OrderEvent();
        event.setOrder(order);
        event.setEventType(type);
        event.setDescription(description);
        event.setCreatedBy(actor);
        orderEventRepository.save(event);
    }
}
