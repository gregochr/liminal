package org.gregochr.liminal.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;

/** Holds each user's open event streams and sends them wake and sleep events. */
@Service
@Slf4j
public class SseEmitterService {

    private final Map<Long, Set<SseEmitter>> emitters = new ConcurrentHashMap<>();
    private final Map<Long, String> usernames = new ConcurrentHashMap<>();
    // Built by hand, so java.time support must be registered by hand: a bare Jackson 2
    // ObjectMapper throws on LocalTime / Instant. No payload carries one today, but the
    // Jackson 3 mapper this replaced handled them, and an SSE event that fails to serialise
    // is only logged. Dates as ISO strings, matching Spring Boot's own mapper.
    private final ObjectMapper objectMapper = JsonMapper.builder()
            .addModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .build();

    /** Opens an event stream for the user, remembering the username for logs. */
    public SseEmitter createEmitter(Long userId, String username) {
        SseEmitter emitter = new SseEmitter(0L); // no timeout — we manage via heartbeat

        emitters.computeIfAbsent(userId, k -> new CopyOnWriteArraySet<>()).add(emitter);
        if (username != null) {
            usernames.put(userId, username);
        }
        int count = getEmitterCount(userId);
        log.info("SSE connected — user={}, observers={}", displayName(userId), count);

        Runnable remove = () -> removeEmitter(userId, emitter);

        emitter.onCompletion(remove);
        emitter.onTimeout(remove);
        emitter.onError(e -> remove.run());

        return emitter;
    }

    // Overload for tests that don't care about username
    /** Opens an event stream for the user. */
    public SseEmitter createEmitter(Long userId) {
        return createEmitter(userId, null);
    }

    /** Sends an event to every stream the user has open, dropping any that fail. */
    public void sendToUser(Long userId, String eventType, Object data) {
        Set<SseEmitter> set = emitters.get(userId);
        if (set == null || set.isEmpty()) {
            log.debug("SSE send skipped — user={}, event={}, no observers", displayName(userId), eventType);
            return;
        }

        String json;
        try {
            json = objectMapper.writeValueAsString(data);
        } catch (Exception e) {
            log.error("SSE serialise failed — user={}, event={}: {}", displayName(userId), eventType, e.getMessage());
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

        log.info("SSE sent — user={}, event={}, data={}, delivered={}, failed={}, observers={}",
                displayName(userId), eventType, json, sent, failed, set.size());
    }

    // Package-private for testing and used by onCompletion/onTimeout/onError callbacks
    void removeEmitter(Long userId, SseEmitter emitter) {
        Set<SseEmitter> set = emitters.get(userId);
        if (set != null) {
            set.remove(emitter);
            int remaining = set.size();
            log.info("SSE disconnected — user={}, observers={}", displayName(userId), remaining);
            if (remaining == 0) {
                emitters.remove(userId);
                usernames.remove(userId);
            }
        }
    }

    // Package-private for testing
    int getEmitterCount(Long userId) {
        Set<SseEmitter> set = emitters.get(userId);
        return set != null ? set.size() : 0;
    }

    private String displayName(Long userId) {
        String name = usernames.get(userId);
        return name != null ? name : "user-" + userId;
    }

    /** Sends a heartbeat on every open stream, which also clears the ones that have gone away. */
    @Scheduled(fixedRate = 25_000)
    public void heartbeat() {
        emitters.forEach((userId, set) -> {
            for (SseEmitter emitter : set) {
                try {
                    emitter.send(SseEmitter.event().comment("heartbeat"));
                } catch (IOException e) {
                    log.warn("SSE heartbeat failed — user={}, dead emitter will be cleaned up", displayName(userId));
                }
            }
        });
    }
}
