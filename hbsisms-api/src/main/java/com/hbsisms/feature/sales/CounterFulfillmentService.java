package com.hbsisms.feature.sales;

import com.hbsisms.common.exception.ApiException;
import com.hbsisms.feature.payment.PaymentStatus;
import com.hbsisms.feature.sales.dto.OrderDetailResponse;
import com.hbsisms.feature.realtime.RealtimeEventService;
import com.hbsisms.feature.system.AuditLogService;
import com.hbsisms.feature.system.CustomerOrderNotifier;
import com.hbsisms.feature.user.AppUser;
import com.hbsisms.feature.user.UserRepository;
import java.util.HashMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Hoàn tất đơn tại quầy: đã thu đủ → OUT đúng lô HOLD (idempotent) → COMPLETED.
 */
@Service
public class CounterFulfillmentService {

    private final SalesOrderRepository salesOrderRepository;
    private final OrderEventRepository orderEventRepository;
    private final OrderAllocationService orderAllocationService;
    private final SalesOrderService salesOrderService;
    private final UserRepository userRepository;
    private final AuditLogService auditLogService;
    private RealtimeEventService realtimeEvents;
    private CustomerOrderNotifier customerOrderNotifier;

    @Autowired
    void setRealtimeEventService(RealtimeEventService realtimeEvents) {
        this.realtimeEvents = realtimeEvents;
    }

    @Autowired
    void setCustomerOrderNotifier(CustomerOrderNotifier customerOrderNotifier) {
        this.customerOrderNotifier = customerOrderNotifier;
    }

    public CounterFulfillmentService(
            SalesOrderRepository salesOrderRepository,
            OrderEventRepository orderEventRepository,
            OrderAllocationService orderAllocationService,
            SalesOrderService salesOrderService,
            UserRepository userRepository,
            AuditLogService auditLogService) {
        this.salesOrderRepository = salesOrderRepository;
        this.orderEventRepository = orderEventRepository;
        this.orderAllocationService = orderAllocationService;
        this.salesOrderService = salesOrderService;
        this.userRepository = userRepository;
        this.auditLogService = auditLogService;
    }

    @Transactional
    public OrderDetailResponse completeAtCounter(Long orderId, Long actorId) {
        // Khóa hàng đơn (FOR UPDATE) trong cùng transaction để tránh xuất kho/hoàn tất đồng thời.
        salesOrderRepository.findByIdForUpdate(orderId);
        SalesOrder order = salesOrderRepository
                .findWithDetailsById(orderId)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy đơn hàng"));

        if (order.getState() == OrderState.CANCELLED) {
            throw ApiException.conflict("Đơn đã hủy");
        }

        // Idempotent: đã COMPLETED → trả về chi tiết, không OUT thêm.
        if (order.getState() == OrderState.COMPLETED) {
            return salesOrderService.getDetail(orderId);
        }

        if (order.getPaymentStatus() != PaymentStatus.PAID) {
            throw ApiException.conflict("Đơn chưa thu đủ — không thể hoàn tất tại quầy");
        }

        if (order.getState() == OrderState.PENDING) {
            throw ApiException.conflict("Đơn chưa xác nhận");
        }

        AppUser actor = actorId == null
                ? null
                : userRepository.findById(actorId).orElse(null);

        int issued = orderAllocationService.issueOutHeldForOrder(order, actorId);
        order.setState(OrderState.COMPLETED);
        salesOrderRepository.save(order);

        OrderEvent event = new OrderEvent();
        event.setOrder(order);
        event.setEventType("completed_counter");
        event.setDescription(
                issued == 0
                        ? "Hoàn tất quầy (idempotent — không trừ thêm)"
                        : "Hoàn tất quầy — xuất " + issued + " khay");
        event.setCreatedBy(actor);
        orderEventRepository.save(event);

        Map<String, Object> detail = new HashMap<>();
        detail.put("issuedQty", issued);
        auditLogService.record(actorId, "complete_counter", "sales_order", order.getId(), detail);
        if (realtimeEvents != null) {
            realtimeEvents.orderUpdated(order);
        }
        if (customerOrderNotifier != null) {
            String code = order.getCode() == null ? "" : order.getCode();
            customerOrderNotifier.notify(
                    order,
                    "order-completed",
                    "Đơn hàng hoàn tất",
                    "Đơn #" + code + " đã hoàn tất tại quầy. Cảm ơn bạn!");
        }

        return salesOrderService.getDetail(orderId);
    }
}
