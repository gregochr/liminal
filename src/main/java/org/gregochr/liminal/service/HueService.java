package org.gregochr.liminal.service;

import gregochr.hue.client.HueBridgeClient;
import gregochr.hue.client.HueRoom;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import lombok.extern.slf4j.Slf4j;
import org.gregochr.liminal.model.HueDevice;
import org.gregochr.liminal.model.PlaybackConfig;
import org.springframework.stereotype.Service;

import org.gregochr.liminal.config.HueClientFactory;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Service
@Slf4j
public class HueService {

    /**
     * Upper bound on any single Hue bridge call.
     *
     * <p>{@code java.net.http} has no client-level read timeout — it is per request, and the
     * requests are built inside hue-java-client — so a bridge that accepts a connection and
     * then never answers is not covered by {@link HueClientFactory}'s connect timeout. This
     * bounds the whole call instead.
     *
     * <p>Short on purpose. These calls sit inline in the wake ramp between volume steps, and
     * losing the lights is always preferable to delaying the alarm.
     */
    static final Duration CALL_TIMEOUT = Duration.ofSeconds(4);

    private final HueClientFactory clientFactory;

    /**
     * Daemon threads: a hung bridge call must never hold JVM shutdown open. The pool is small
     * and unbounded queues are avoided by construction — callers are already serialised by
     * the ramp loop.
     */
    private final ExecutorService callExecutor = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "hue-call");
        t.setDaemon(true);
        return t;
    });

    public HueService(HueClientFactory clientFactory) {
        this.clientFactory = clientFactory;
    }

    /**
     * Runs a bridge call with a hard time bound, returning {@code fallback} if it overruns.
     *
     * <p>The future is cancelled with {@code mayInterruptIfRunning}, so the blocked thread is
     * released rather than leaked. Timeouts are logged at WARN and swallowed, matching the
     * existing contract that a Hue failure must never interrupt a wake or sleep flow.
     */
    <T> T callWithTimeout(String description, Callable<T> call, T fallback) {
        Future<T> future = callExecutor.submit(call);
        try {
            return future.get(CALL_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            future.cancel(true);
            log.warn("Hue call timed out after {}s — {}", CALL_TIMEOUT.toSeconds(), description);
            return fallback;
        } catch (InterruptedException e) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            return fallback;
        } catch (Exception e) {
            log.warn("Hue call failed — {}: {}", description, e.getMessage());
            return fallback;
        }
    }

    @CircuitBreaker(name = "hue")
    public List<HueDevice> getAvailableRooms(PlaybackConfig config) {
        if (!isConfigured(config)) {
            return List.of();
        }
        HueBridgeClient client = createClient(config);
        List<HueRoom> rooms = callWithTimeout("getRooms", client::getRooms, List.of());
        log.info("Hue rooms fetched — bridgeIp={}, count={}", config.getHueBridgeIp(), rooms.size());
        return rooms.stream()
                .map(r -> new HueDevice(r.groupedLightId(), r.name()))
                .toList();
    }

    @CircuitBreaker(name = "hue")
    public void setBrightness(List<String> groupedLightIds, int brightness, PlaybackConfig config) {
        if (!isConfigured(config) || !config.isHueEnabled() || groupedLightIds == null || groupedLightIds.isEmpty()) {
            return;
        }
        HueBridgeClient client = createClient(config);
        for (String id : groupedLightIds) {
            // Bounded per light, not per batch: one unresponsive group must not consume the
            // whole budget and starve the rest.
            boolean ok = callWithTimeout("setBrightness roomId=" + id,
                    () -> client.setBrightness(id, brightness), false);
            if (!ok) {
                log.warn("Hue setBrightness failed — roomId={}, brightness={}", id, brightness);
            }
        }
    }

    @CircuitBreaker(name = "hue")
    public void setOn(List<String> groupedLightIds, boolean on, PlaybackConfig config) {
        if (!isConfigured(config) || !config.isHueEnabled() || groupedLightIds == null || groupedLightIds.isEmpty()) {
            return;
        }
        HueBridgeClient client = createClient(config);
        for (String id : groupedLightIds) {
            boolean ok = callWithTimeout("setOn roomId=" + id,
                    () -> client.setOn(id, on), false);
            if (!ok) {
                log.warn("Hue setOn failed — roomId={}, on={}", id, on);
            }
        }
    }

    /**
     * Sends a competing "full brightness cool white" command to all configured Hue groups,
     * simulating another app overriding Liminal's fade mid-sequence.
     */
    public void sendExternalOverride(PlaybackConfig config) {
        if (!isConfigured(config) || !config.isHueEnabled()
                || config.getHueRoomIds() == null || config.getHueRoomIds().isEmpty()) {
            return;
        }
        HueBridgeClient client = createClient(config);
        for (String id : config.getHueRoomIds()) {
            // Full brightness (254), cool white (153 mireds ≈ 6500 K), 1-second transition
            boolean ok = client.setGroupLightState(id, 254, 153, 10);
            log.warn("[CHAOS] Hue external override sent — glId={}, ok={}", id, ok);
        }
    }

    public boolean isConfigured(PlaybackConfig config) {
        return config.getHueBridgeIp() != null && !config.getHueBridgeIp().isBlank()
                && config.getHueAppKey() != null && !config.getHueAppKey().isBlank();
    }

    // Package-private for testing — the factory call is otherwise hard to stub.
    HueBridgeClient createClient(PlaybackConfig config) {
        return clientFactory.create(config.getHueBridgeIp(), config.getHueAppKey());
    }
}
