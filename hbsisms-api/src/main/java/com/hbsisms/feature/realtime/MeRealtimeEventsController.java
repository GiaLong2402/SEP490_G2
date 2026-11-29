package com.hbsisms.feature.realtime;

import com.hbsisms.common.exception.ApiException;
import com.hbsisms.security.AuthUser;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** SSE kênh khách — chỉ nhận event gắn userId / đơn của họ. */
@RestController
@RequestMapping("/me/events")
public class MeRealtimeEventsController {

    private final SseHub hub;

    public MeRealtimeEventsController(SseHub hub) {
        this.hub = hub;
    }

    @GetMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@AuthenticationPrincipal AuthUser actor) {
        if (actor == null || actor.id() == null) {
            throw ApiException.forbidden("Cần đăng nhập");
        }
        return hub.subscribeUser(actor.id());
    }
}
