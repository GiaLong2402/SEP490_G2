package com.hbsisms.feature.realtime;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** Giữ SSE emitters: kênh staff (broadcast) + kênh theo userId (khách / thông báo). */
@Component
public class SseHub {

    private static final Logger log = LoggerFactory.getLogger(SseHub.class);
    /** 0 = no timeout; client reconnects on drop. */
    private static final long TIMEOUT_MS = 0L;

    private final ObjectMapper objectMapper;
    private final List<SseEmitter> staffEmitters = new CopyOnWriteArrayList<>();
    private final ConcurrentHashMap<Long, CopyOnWriteArrayList<SseEmitter>> userEmitters =
            new ConcurrentHashMap<>();

    public SseHub(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /**
     * Staff nhận broadcast (đơn/giao/LSX) trên kênh chung và thông báo cá nhân theo {@code userId}.
     */
    public SseEmitter subscribeStaff(Long userId) {
        SseEmitter emitter = newEmitter();
        staffEmitters.add(emitter);
        CopyOnWriteArrayList<SseEmitter> userList = null;
        if (userId != null) {
            userList = userEmitters.computeIfAbsent(userId, id -> new CopyOnWriteArrayList<>());
            userList.add(emitter);
        }
        final CopyOnWriteArrayList<SseEmitter> boundUserList = userList;
        bindLifecycle(emitter, () -> {
            staffEmitters.remove(emitter);
            if (userId != null && boundUserList != null) {
                boundUserList.remove(emitter);
                if (boundUserList.isEmpty()) {
                    userEmitters.remove(userId, boundUserList);
                }
            }
        });
        sendComment(emitter, "connected");
        return emitter;
    }

    public SseEmitter subscribeUser(Long userId) {
        SseEmitter emitter = newEmitter();
        userEmitters.computeIfAbsent(userId, id -> new CopyOnWriteArrayList<>()).add(emitter);
        bindLifecycle(emitter, () -> {
            CopyOnWriteArrayList<SseEmitter> list = userEmitters.get(userId);
            if (list != null) {
                list.remove(emitter);
                if (list.isEmpty()) {
                    userEmitters.remove(userId, list);
                }
            }
        });
        sendComment(emitter, "connected");
        return emitter;
    }

    public void broadcastStaff(RealtimeEvent event) {
        sendAll(staffEmitters, event);
    }

    public void sendToUser(Long userId, RealtimeEvent event) {
        if (userId == null) {
            return;
        }
        CopyOnWriteArrayList<SseEmitter> list = userEmitters.get(userId);
        if (list == null || list.isEmpty()) {
            return;
        }
        sendAll(list, event);
    }

    @Scheduled(fixedRate = 15_000)
    public void heartbeat() {
        for (SseEmitter emitter : staffEmitters) {
            sendComment(emitter, "ping");
        }
        for (Map.Entry<Long, CopyOnWriteArrayList<SseEmitter>> entry : userEmitters.entrySet()) {
            for (SseEmitter emitter : entry.getValue()) {
                sendComment(emitter, "ping");
            }
        }
    }

    private static SseEmitter newEmitter() {
        return new SseEmitter(TIMEOUT_MS);
    }

    private static void bindLifecycle(SseEmitter emitter, Runnable cleanup) {
        emitter.onCompletion(cleanup);
        emitter.onTimeout(cleanup);
        emitter.onError(ex -> cleanup.run());
    }

    private void sendAll(List<SseEmitter> emitters, RealtimeEvent event) {
        Payload payload = new Payload(event.type().name(), event.id(), event.orderId(), event.userId());
        // Prefetch JSON as text/plain so Spring không quote thêm string JSON.
        final String json;
        try {
            json = objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException e) {
            log.warn("SSE serialize failed: {}", e.getMessage());
            return;
        }
        for (SseEmitter emitter : emitters) {
            try {
                emitter.send(SseEmitter.event().name("realtime").data(json, MediaType.TEXT_PLAIN));
            } catch (IOException | IllegalStateException ex) {
                try {
                    emitter.complete();
                } catch (Exception ignored) {
                    // already closed
                }
            }
        }
    }

    private static void sendComment(SseEmitter emitter, String comment) {
        try {
            emitter.send(SseEmitter.event().comment(comment));
        } catch (IOException | IllegalStateException ex) {
            try {
                emitter.complete();
            } catch (Exception ignored) {
                // already closed
            }
        }
    }

    private record Payload(String type, Long id, Long orderId, Long userId) {}
}
