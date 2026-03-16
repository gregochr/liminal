package org.gregochr.liminal.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;

@Service
@Slf4j
public class SseEmitterService {

    private final Map<Long, Set<SseEmitter>> emitters = new ConcurrentHashMap<>();
    private final ObjectMapper objectMapper = new ObjectMapper();

    public SseEmitter createEmitter(Long userId) {
        SseEmitter emitter = new SseEmitter(0L); // no timeout — we manage via heartbeat

        emitters.computeIfAbsent(userId, k -> new CopyOnWriteArraySet<>()).add(emitter);
        int count = getEmitterCount(userId);
        log.info("SSE connected — user={}, observers={}", userId, count);

        Runnable remove = () -> removeEmitter(userId, emitter);

        emitter.onCompletion(remove);
        emitter.onTimeout(remove);
        emitter.onError(e -> remove.run());

        return emitter;
    }

    public void sendToUser(Long userId, String eventType, Object data) {
        Set<SseEmitter> set = emitters.get(userId);
        if (set == null || set.isEmpty()) {
            log.debug("SSE send skipped — user={}, event={}, no observers", userId, eventType);
            return;
        }

        String json;
        try {
            json = objectMapper.writeValueAsString(data);
        } catch (Exception e) {
            log.error("SSE serialise failed — user={}, event={}: {}", userId, eventType, e.getMessage());
            return;
        }

        int sent = 0;
        int failed = 0;
        for (SseEmitter emitter : set) {
            try {
                emitter.send(SseEmitter.event().name(eventType).data(json));
                sent++;
            } catch (IOException e) {
                failed++;
            }
        }

        log.info("SSE sent — user={}, event={}, delivered={}, failed={}, observers={}",
                userId, eventType, sent, failed, set.size());
    }

    // Package-private for testing and used by onCompletion/onTimeout/onError callbacks
    void removeEmitter(Long userId, SseEmitter emitter) {
        Set<SseEmitter> set = emitters.get(userId);
        if (set != null) {
            set.remove(emitter);
            int remaining = set.size();
            if (remaining == 0) {
                emitters.remove(userId);
            }
            log.info("SSE disconnected — user={}, observers={}", userId, remaining);
        }
    }

    // Package-private for testing
    int getEmitterCount(Long userId) {
        Set<SseEmitter> set = emitters.get(userId);
        return set != null ? set.size() : 0;
    }

    @Scheduled(fixedRate = 25_000)
    public void heartbeat() {
        emitters.forEach((userId, set) -> {
            for (SseEmitter emitter : set) {
                try {
                    emitter.send(SseEmitter.event().comment("heartbeat"));
                } catch (IOException e) {
                    log.warn("SSE heartbeat failed — user={}, dead emitter will be cleaned up", userId);
                }
            }
        });
    }
}
