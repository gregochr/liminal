package org.gregochr.liminal.service;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.extern.slf4j.Slf4j;
import org.gregochr.liminal.model.PlaybackConfig;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Service
@Slf4j
public class SonosEventService {

    private final SonosPlaybackService sonosPlaybackService;
    private final SseEmitterService sseEmitterService;
    private final NotificationService notificationService;

    private final Map<String, ActiveRampContext> activeRamps = new ConcurrentHashMap<>();
    private final Map<String, Instant> lastCallbackReceived = new ConcurrentHashMap<>();

    // Chaos mode
    private volatile Instant callbackBlockedUntil = Instant.MIN;

    public SonosEventService(SonosPlaybackService sonosPlaybackService,
                             SseEmitterService sseEmitterService,
                             NotificationService notificationService) {
        this.sonosPlaybackService = sonosPlaybackService;
        this.sseEmitterService = sseEmitterService;
        this.notificationService = notificationService;
    }

    public void handleEvent(String namespace, String type, String targetType,
                            String targetValue, String householdId, JsonNode body) {
        ActiveRampContext ctx = activeRamps.get(targetValue);

        if (ctx != null) {
            String username = ctx.username();
            log.info("Sonos event received — namespace={}, type={}, groupId={}, user={}",
                    namespace, type, targetValue, username);
            lastCallbackReceived.put(targetValue, Instant.now());
        } else {
            log.debug("Sonos event ignored — no active ramp for groupId={}", targetValue);
            return;
        }

        if ("playback".equals(namespace)) {
            handlePlaybackEvent(targetValue, ctx, body);
        } else if ("groupVolume".equals(namespace)) {
            handleVolumeEvent(targetValue, ctx, body);
        }
    }

    private void handlePlaybackEvent(String groupId, ActiveRampContext ctx, JsonNode body) {
        if (body == null) return;

        String state = body.path("playbackState").asText("");
        if ("PLAYBACK_STATE_PAUSED".equals(state) || "PLAYBACK_STATE_IDLE".equals(state)) {
            log.warn("Playback dropped during ramp — user={}, groupId={}, state={}, attempting restart",
                    ctx.username(), groupId, state);

            sseEmitterService.sendToUser(ctx.userId(), "playback:dropped",
                    Map.of("groupId", groupId, "detectedBy", "callback"));

            try {
                sonosPlaybackService.startPlayback(ctx.source(), ctx.deviceIds(), ctx.config());
                log.info("Playback restarted after drop — user={}, groupId={}", ctx.username(), groupId);

                sseEmitterService.sendToUser(ctx.userId(), "playback:recovered",
                        Map.of("groupId", groupId));
            } catch (Exception e) {
                log.error("Playback restart failed — user={}, groupId={}, error={}",
                        ctx.username(), groupId, e.getMessage());

                sseEmitterService.sendToUser(ctx.userId(), "playback:failed",
                        Map.of("groupId", groupId, "error", String.valueOf(e.getMessage())));

                notificationService.sendToUser(ctx.userId(), "Playback Lost",
                        "Music stopped unexpectedly and could not be restarted");
            }
        }
    }

    private void handleVolumeEvent(String groupId, ActiveRampContext ctx, JsonNode body) {
        if (body == null) return;
        int volume = body.path("volume").asInt(-1);
        if (volume >= 0) {
            log.debug("Sonos volume event — user={}, groupId={}, volume={}%", ctx.username(), groupId, volume);
        }
    }

    // -- Ramp context management --

    public void registerRamp(String groupId, ActiveRampContext context) {
        activeRamps.put(groupId, context);
        lastCallbackReceived.put(groupId, Instant.now());
        log.info("Ramp context registered — user={}, groupId={}, isSleep={}",
                context.username(), groupId, context.isSleepRamp());
    }

    public void deregisterRamp(String groupId) {
        ActiveRampContext removed = activeRamps.remove(groupId);
        lastCallbackReceived.remove(groupId);
        if (removed != null) {
            log.info("Ramp context deregistered — user={}, groupId={}", removed.username(), groupId);
        }
    }

    public boolean hasActiveRamp(String groupId) {
        return activeRamps.containsKey(groupId);
    }

    public PlaybackConfig getAnyActiveConfig() {
        return activeRamps.values().stream()
                .map(ActiveRampContext::config)
                .filter(c -> c != null)
                .findFirst()
                .orElse(null);
    }

    // -- Stale callback detection --

    public boolean isCallbackStale(String groupId) {
        Instant last = lastCallbackReceived.get(groupId);
        if (last == null) return false;
        return Instant.now().isAfter(last.plusSeconds(300)); // 5 minutes
    }

    public void markCallbackReceived(String groupId) {
        lastCallbackReceived.put(groupId, Instant.now());
    }

    // -- Chaos mode --

    public void blockCallbacks(int durationSeconds) {
        callbackBlockedUntil = Instant.now().plusSeconds(durationSeconds);
        log.info("Chaos injected — type=block-callbacks, duration={}s", durationSeconds);
    }

    public void clearChaos() {
        callbackBlockedUntil = Instant.MIN;
    }

    public boolean isCallbackBlocked() {
        return Instant.now().isBefore(callbackBlockedUntil);
    }

    // -- Context record --

    public record ActiveRampContext(
            Long userId,
            String username,
            Long alarmId,
            String serviceType,
            PlaybackSource source,
            List<String> deviceIds,
            boolean isSleepRamp,
            PlaybackConfig config
    ) {}
}
