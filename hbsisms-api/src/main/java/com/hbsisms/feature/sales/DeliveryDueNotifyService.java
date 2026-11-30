package com.hbsisms.feature.sales;

import com.hbsisms.feature.role.DefaultRoles;
import com.hbsisms.feature.system.NotificationService;
import com.hbsisms.feature.user.AppUser;
import com.hbsisms.feature.user.UserRepository;
import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Job nhắc chuông khi đến ngày lịch giao: đợt {@code READY} + đơn TO_SHIP/PARTIAL.
 * Chống trùng bằng {@code OrderEvent.eventType = delivery_due_today}.
 */
@Service
public class DeliveryDueNotifyService {

    static final String EVENT_TYPE = "delivery_due_today";
    static final String NOTIFY_TYPE = "delivery-due-today";

    private static final Logger log = LoggerFactory.getLogger(DeliveryDueNotifyService.class);
    private static final DateTimeFormatter DATE_LABEL = DateTimeFormatter.ofPattern("dd/MM");
    private static final Set<OrderState> ORDER_STATES = EnumSet.of(OrderState.TO_SHIP, OrderState.PARTIAL);

    private final DeliveryRepository deliveryRepository;
    private final OrderEventRepository orderEventRepository;
    private final UserRepository userRepository;
    private final NotificationService notificationService;
    private final Clock clock;

    public DeliveryDueNotifyService(
            DeliveryRepository deliveryRepository,
            OrderEventRepository orderEventRepository,
            UserRepository userRepository,
            NotificationService notificationService,
            Clock clock) {
        this.deliveryRepository = deliveryRepository;
        this.orderEventRepository = orderEventRepository;
        this.userRepository = userRepository;
        this.notificationService = notificationService;
        this.clock = clock;
    }

    /** @return số đợt đã gửi nhắc (sau dedupe) */
    @Transactional
    public int run() {
        LocalDate today = LocalDate.now(clock);
        List<Delivery> due = deliveryRepository.findDueForNotify(today, DeliveryState.READY, ORDER_STATES);
        int notified = 0;
        for (Delivery delivery : due) {
            if (notifyIfNeeded(delivery, today)) {
                notified++;
            }
        }
        if (notified > 0) {
            log.info("Delivery-due notify: {} delivery(ies) for {}", notified, today);
        }
        return notified;
    }

    private boolean notifyIfNeeded(Delivery delivery, LocalDate today) {
        SalesOrder order = delivery.getOrder();
        if (order == null || order.getId() == null) {
            return false;
        }
        if (orderEventRepository.existsByOrder_IdAndEventType(order.getId(), EVENT_TYPE)) {
            return false;
        }

        String orderCode = order.getCode() == null ? ("#" + order.getId()) : order.getCode();
        String deliveryCode = delivery.getCode() == null ? ("#" + delivery.getId()) : delivery.getCode();
        String method = DeliveryService.methodLabel(delivery.getFulfillmentMethod());
        String body = "Đơn "
                + orderCode
                + " · đợt "
                + deliveryCode
                + " · lịch "
                + today.format(DATE_LABEL)
                + " · "
                + method;
        String link = "/orders/" + order.getId();

        Map<Long, AppUser> recipients = new LinkedHashMap<>();
        AppUser placedBy = order.getPlacedBy();
        if (placedBy != null && placedBy.isActive() && placedBy.getId() != null) {
            recipients.put(placedBy.getId(), placedBy);
        }
        for (AppUser u : userRepository.findByRole_CodeAndActiveTrue(DefaultRoles.SALES)) {
            if (u.getId() != null) {
                recipients.putIfAbsent(u.getId(), u);
            }
        }
        for (AppUser u : userRepository.findByRole_CodeAndActiveTrue(DefaultRoles.OWNER)) {
            if (u.getId() != null) {
                recipients.putIfAbsent(u.getId(), u);
            }
        }

        for (AppUser user : recipients.values()) {
            notificationService.notifyUser(user, NOTIFY_TYPE, "Đến ngày giao", body, link);
        }

        OrderEvent event = new OrderEvent();
        event.setOrder(order);
        event.setEventType(EVENT_TYPE);
        event.setDescription("Nhắc chuông đến ngày giao " + deliveryCode + " (" + today.format(DATE_LABEL) + ")");
        orderEventRepository.save(event);
        return true;
    }
}
