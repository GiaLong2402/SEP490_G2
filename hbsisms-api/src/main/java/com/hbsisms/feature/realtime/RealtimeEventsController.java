package com.hbsisms.feature.realtime;

import com.hbsisms.common.exception.ApiException;
import com.hbsisms.feature.role.DefaultRoles;
import com.hbsisms.security.AuthUser;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** SSE kênh nội bộ (staff) — đơn / thanh toán / giao / LSX / thông báo shop. */
@RestController
@RequestMapping("/events")
public class RealtimeEventsController {

    private final SseHub hub;

    public RealtimeEventsController(SseHub hub) {
        this.hub = hub;
    }

    @GetMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@AuthenticationPrincipal AuthUser actor) {
        requireStaff(actor);
        return hub.subscribeStaff(actor.id());
    }

    private static void requireStaff(AuthUser actor) {
        if (actor == null || actor.id() == null) {
            throw ApiException.forbidden("Cần đăng nhập");
        }
        if (DefaultRoles.CUSTOMER.equals(actor.roleCode())) {
            throw ApiException.forbidden("Chỉ nhân viên nội bộ");
        }
    }
}
