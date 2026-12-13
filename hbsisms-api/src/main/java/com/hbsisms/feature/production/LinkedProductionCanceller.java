package com.hbsisms.feature.production;

import com.hbsisms.feature.realtime.RealtimeEventService;
import com.hbsisms.feature.role.DefaultRoles;
import com.hbsisms.feature.sales.SalesOrder;
import com.hbsisms.feature.system.AuditLogService;
import com.hbsisms.feature.system.OwnerNotifier;
import com.hbsisms.feature.system.StaffNotifier;
import com.hbsisms.feature.user.AppUser;
import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Đơn của khách bị hủy thì xử lý luôn lệnh sản xuất gắn với đơn: chưa xuất nguyên liệu → tự hủy và báo kho;
 * đã xuất → giữ nguyên, báo Chủ quyết định.
 */
@Component
public class LinkedProductionCanceller {

    private static final int REASON_MAX = 600;

    private final ProductionOrderRepository productionOrderRepository;
    private final MaterialIssueService materialIssueService;
    private final AuditLogService auditLogService;
    private final StaffNotifier staffNotifier;
    private final OwnerNotifier ownerNotifier;
    private final RealtimeEventService realtimeEvents;
    private final Clock clock;

    public LinkedProductionCanceller(
            ProductionOrderRepository productionOrderRepository,
            MaterialIssueService materialIssueService,
            AuditLogService auditLogService,
            StaffNotifier staffNotifier,
            OwnerNotifier ownerNotifier,
            RealtimeEventService realtimeEvents,
            Clock clock) {
        this.productionOrderRepository = productionOrderRepository;
        this.materialIssueService = materialIssueService;
        this.auditLogService = auditLogService;
        this.staffNotifier = staffNotifier;
        this.ownerNotifier = ownerNotifier;
        this.realtimeEvents = realtimeEvents;
        this.clock = clock;
    }

    /** Gọi trong cùng giao dịch hủy đơn. */
    @Transactional
    public void onSalesOrderCancelled(SalesOrder salesOrder, String reason, AppUser actor) {
        for (Long id : productionOrderRepository.findIdsBySalesOrderId(salesOrder.getId())) {
            ProductionOrder order = productionOrderRepository.findByIdForUpdate(id).orElse(null);
            if (order == null
                    || order.getStatus() == ProductionOrderStatus.CANCELLED
                    || order.getStatus() == ProductionOrderStatus.COMPLETED) {
                continue;
            }
            if (materialsIssued(order)) {
                ownerNotifier.notifyOwners(
                        "production-order-lost",
                        "Đơn của khách đã hủy, lệnh SX đang làm dở",
                        "Đơn " + salesOrder.getCode() + " đã hủy nhưng " + label(order)
                                + " đã xuất nguyên liệu nên vẫn giữ nguyên. Vui lòng quyết định làm tiếp hay không.",
                        link(order));
            } else {
                cancel(order, salesOrder, reason, actor);
            }
        }
    }

    private void cancel(ProductionOrder order, SalesOrder salesOrder, String reason, AppUser actor) {
        ProductionOrderStatus previous = order.getStatus();
        String why = QuickReasons.CUSTOMER_ORDER_GONE + ": đơn " + salesOrder.getCode() + " đã hủy"
                + (reason == null || reason.isBlank() ? "" : " (" + reason.trim() + ")");
        if (why.length() > REASON_MAX) {
            why = why.substring(0, REASON_MAX);
        }
        materialIssueService.cancelIfPending(order.getMaterialIssue());
        order.setStatus(ProductionOrderStatus.CANCELLED);
        order.setCancelReason(why);
        order.setCancelledBy(actor);
        order.setCancelledAt(clock.instant());
        productionOrderRepository.save(order);

        Map<String, Object> detail = new HashMap<>();
        detail.put("code", order.getCode());
        detail.put("status", ProductionOrderStatus.CANCELLED.code());
        detail.put("previousStatus", previous.code());
        detail.put("reason", why);
        auditLogService.record(
                actor == null ? null : actor.getId(), "cancel", ProductionOrderService.REF_TYPE, order.getId(), detail);
        realtimeEvents.productionUpdated(order.getId());
        staffNotifier.notifyRoles(
                List.of(DefaultRoles.WAREHOUSE),
                "production-cancelled",
                "Lệnh SX đã hủy theo đơn của khách",
                "Đơn " + salesOrder.getCode() + " đã hủy nên " + label(order) + " cũng hủy theo, không cần làm nữa.",
                link(order));
    }

    private static boolean materialsIssued(ProductionOrder order) {
        boolean notStarted = order.getStatus() == ProductionOrderStatus.DRAFT
                || order.getStatus() == ProductionOrderStatus.APPROVED;
        return !notStarted
                || (order.getMaterialIssue() != null
                        && order.getMaterialIssue().getStatus() == MaterialIssueStatus.COMPLETED);
    }

    private static String label(ProductionOrder order) {
        return "lệnh " + order.getCode()
                + (order.getProduct() == null ? "" : " · " + order.getProduct().getName());
    }

    private static String link(ProductionOrder order) {
        return "/production-orders/" + order.getId();
    }
}
