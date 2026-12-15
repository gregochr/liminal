package org.gregochr.liminal.service;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.extern.slf4j.Slf4j;
import org.gregochr.liminal.model.PlaybackConfig;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Keeps track of Sonos fades that are running and reacts to the playback events the speakers report. */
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

    /** Creates the service with the Sonos playback service and the push service. */
    public SonosEventService(SonosPlaybackService sonosPlaybackService,
                             SseEmitterService sseEmitterService,
                             NotificationService notificationService) {
        this.sonosPlaybackService = sonosPlaybackService;
        this.sseEmitterService = sseEmitterService;
        this.notificationService = notificationService;
    }

    /** Handles one verified Sonos event for a target that has a fade running. */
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
        if (body == null) {
            return;
        }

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
        if (body == null) {
            return;
        }
        int volume = body.path("volume").asInt(-1);
        if (volume >= 0) {
            log.debug("Sonos volume event — user={}, groupId={}, volume={}%", ctx.username(), groupId, volume);
        }
    }

    // -- Ramp context management --

    /** Registers a running fade so events for its group are acted on. */
    public void registerRamp(String groupId, ActiveRampContext context) {
        activeRamps.put(groupId, context);
        lastCallbackReceived.put(groupId, Instant.now());
        log.info("Ramp context registered — user={}, groupId={}, isSleep={}",
                context.username(), groupId, context.isSleepRamp());
    }

    /** Forgets a fade once it has finished. */
    public void deregisterRamp(String groupId) {
        ActiveRampContext removed = activeRamps.remove(groupId);
        lastCallbackReceived.remove(groupId);
        if (removed != null) {
            log.info("Ramp context deregistered — user={}, groupId={}", removed.username(), groupId);
        }
    }

    /** Tells whether a fade is running for the group. */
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

    /** Tells whether no callback has arrived for the group within the staleness window. */
    public boolean isCallbackStale(String groupId) {
        Instant last = lastCallbackReceived.get(groupId);
        if (last == null) {
            return false;
        }
        return Instant.now().isAfter(last.plusSeconds(300)); // 5 minutes
    }

    /** Records that a callback has just arrived for the group. */
    public void markCallbackReceived(String groupId) {
        lastCallbackReceived.put(groupId, Instant.now());
    }

    // -- Chaos mode --

    /** Rejects incoming callbacks for the given number of seconds, for fault injection. */
    public void blockCallbacks(int durationSeconds) {
        callbackBlockedUntil = Instant.now().plusSeconds(durationSeconds);
        log.info("Chaos injected — type=block-callbacks, duration={}s", durationSeconds);
    }

    /** Ends the callback block. */
    public void clearChaos() {
        callbackBlockedUntil = Instant.MIN;
    }

    public boolean isCallbackBlocked() {
        return Instant.now().isBefore(callbackBlockedUntil);
    }

    // -- Context record --

    /** What a running fade needs when an event arrives for its group. */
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
