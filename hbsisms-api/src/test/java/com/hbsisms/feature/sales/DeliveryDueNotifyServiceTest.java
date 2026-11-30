package com.hbsisms.feature.sales;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.hbsisms.feature.role.DefaultRoles;
import com.hbsisms.feature.system.NotificationService;
import com.hbsisms.feature.user.AppUser;
import com.hbsisms.feature.user.UserRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.EnumSet;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class DeliveryDueNotifyServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-01T02:00:00Z");
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 1);

    @Mock
    private DeliveryRepository deliveryRepository;
    @Mock
    private OrderEventRepository orderEventRepository;
    @Mock
    private UserRepository userRepository;
    @Mock
    private NotificationService notificationService;

    private DeliveryDueNotifyService service;
    private AppUser sales;
    private AppUser owner;
    private AppUser placedBy;

    @BeforeEach
    void setUp() {
        service = new DeliveryDueNotifyService(
                deliveryRepository,
                orderEventRepository,
                userRepository,
                notificationService,
                Clock.fixed(NOW, ZoneOffset.UTC));
        sales = user(2L, "Sale A");
        owner = user(3L, "Owner");
        placedBy = user(9L, "Placed By");
    }

    @Test
    void run_readyToday_notifiesAndWritesEvent() {
        SalesOrder order = order(100L, "SO-100", OrderState.TO_SHIP, placedBy);
        Delivery delivery = delivery(50L, "DL-50", order, DeliveryState.READY, TODAY);
        when(deliveryRepository.findDueForNotify(
                        eq(TODAY), eq(DeliveryState.READY), eq(EnumSet.of(OrderState.TO_SHIP, OrderState.PARTIAL))))
                .thenReturn(List.of(delivery));
        when(orderEventRepository.existsByOrder_IdAndEventType(100L, DeliveryDueNotifyService.EVENT_TYPE))
                .thenReturn(false);
        when(userRepository.findByRole_CodeAndActiveTrue(DefaultRoles.SALES)).thenReturn(List.of(sales));
        when(userRepository.findByRole_CodeAndActiveTrue(DefaultRoles.OWNER)).thenReturn(List.of(owner));

        assertThat(service.run()).isEqualTo(1);

        verify(notificationService)
                .notifyUser(
                        eq(placedBy),
                        eq(DeliveryDueNotifyService.NOTIFY_TYPE),
                        eq("Đến ngày giao"),
                        any(),
                        eq("/orders/100"));
        verify(notificationService)
                .notifyUser(eq(sales), eq(DeliveryDueNotifyService.NOTIFY_TYPE), eq("Đến ngày giao"), any(), eq("/orders/100"));
        verify(notificationService)
                .notifyUser(eq(owner), eq(DeliveryDueNotifyService.NOTIFY_TYPE), eq("Đến ngày giao"), any(), eq("/orders/100"));

        ArgumentCaptor<OrderEvent> eventCaptor = ArgumentCaptor.forClass(OrderEvent.class);
        verify(orderEventRepository).save(eventCaptor.capture());
        assertThat(eventCaptor.getValue().getEventType()).isEqualTo(DeliveryDueNotifyService.EVENT_TYPE);
        assertThat(eventCaptor.getValue().getOrder()).isSameAs(order);
    }

    @Test
    void run_alreadyNotified_skips() {
        SalesOrder order = order(100L, "SO-100", OrderState.TO_SHIP, placedBy);
        Delivery delivery = delivery(50L, "DL-50", order, DeliveryState.READY, TODAY);
        when(deliveryRepository.findDueForNotify(
                        eq(TODAY), eq(DeliveryState.READY), eq(EnumSet.of(OrderState.TO_SHIP, OrderState.PARTIAL))))
                .thenReturn(List.of(delivery));
        when(orderEventRepository.existsByOrder_IdAndEventType(100L, DeliveryDueNotifyService.EVENT_TYPE))
                .thenReturn(true);

        assertThat(service.run()).isZero();
        verify(notificationService, never()).notifyUser(any(), any(), any(), any(), any());
        verify(orderEventRepository, never()).save(any());
    }

    @Test
    void run_secondPass_noSpam() {
        SalesOrder order = order(100L, "SO-100", OrderState.TO_SHIP, placedBy);
        Delivery delivery = delivery(50L, "DL-50", order, DeliveryState.READY, TODAY);
        when(deliveryRepository.findDueForNotify(
                        eq(TODAY), eq(DeliveryState.READY), eq(EnumSet.of(OrderState.TO_SHIP, OrderState.PARTIAL))))
                .thenReturn(List.of(delivery));
        when(orderEventRepository.existsByOrder_IdAndEventType(100L, DeliveryDueNotifyService.EVENT_TYPE))
                .thenReturn(false)
                .thenReturn(true);
        when(userRepository.findByRole_CodeAndActiveTrue(DefaultRoles.SALES)).thenReturn(List.of(sales));
        when(userRepository.findByRole_CodeAndActiveTrue(DefaultRoles.OWNER)).thenReturn(List.of());

        assertThat(service.run()).isEqualTo(1);
        assertThat(service.run()).isZero();
        verify(notificationService, times(2)).notifyUser(any(), any(), any(), any(), any()); // placedBy + sales once
        verify(orderEventRepository, times(1)).save(any());
    }

    @Test
    void run_emptyDueList_noop() {
        when(deliveryRepository.findDueForNotify(
                        eq(TODAY), eq(DeliveryState.READY), eq(EnumSet.of(OrderState.TO_SHIP, OrderState.PARTIAL))))
                .thenReturn(List.of());

        assertThat(service.run()).isZero();
        verify(notificationService, never()).notifyUser(any(), any(), any(), any(), any());
    }

    @Test
    void run_placedByAlsoSales_notifiesOncePerUser() {
        when(userRepository.findByRole_CodeAndActiveTrue(DefaultRoles.SALES)).thenReturn(List.of(placedBy));
        when(userRepository.findByRole_CodeAndActiveTrue(DefaultRoles.OWNER)).thenReturn(List.of());
        SalesOrder order = order(100L, "SO-100", OrderState.TO_SHIP, placedBy);
        Delivery delivery = delivery(50L, "DL-50", order, DeliveryState.READY, TODAY);
        when(deliveryRepository.findDueForNotify(
                        eq(TODAY), eq(DeliveryState.READY), eq(EnumSet.of(OrderState.TO_SHIP, OrderState.PARTIAL))))
                .thenReturn(List.of(delivery));
        when(orderEventRepository.existsByOrder_IdAndEventType(100L, DeliveryDueNotifyService.EVENT_TYPE))
                .thenReturn(false);

        assertThat(service.run()).isEqualTo(1);
        verify(notificationService, times(1))
                .notifyUser(eq(placedBy), eq(DeliveryDueNotifyService.NOTIFY_TYPE), eq("Đến ngày giao"), any(), eq("/orders/100"));
    }

    private static AppUser user(long id, String name) {
        AppUser u = new AppUser();
        setId(u, id);
        u.setFullName(name);
        u.setActive(true);
        return u;
    }

    private static SalesOrder order(long id, String code, OrderState state, AppUser placedBy) {
        SalesOrder o = new SalesOrder();
        setId(o, id);
        o.setCode(code);
        o.setState(state);
        o.setPlacedBy(placedBy);
        return o;
    }

    private static Delivery delivery(
            long id, String code, SalesOrder order, DeliveryState state, LocalDate scheduled) {
        Delivery d = new Delivery();
        setId(d, id);
        d.setCode(code);
        d.setOrder(order);
        d.setState(state);
        d.setScheduledDate(scheduled);
        d.setFulfillmentMethod(FulfillmentMethod.SHOP_DELIVERY);
        return d;
    }

    private static void setId(Object entity, Long id) {
        try {
            var field = entity.getClass().getDeclaredField("id");
            field.setAccessible(true);
            field.set(entity, id);
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
