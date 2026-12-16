package org.gregochr.liminal.service;

import gregochr.hue.client.HueBridgeClient;
import gregochr.hue.client.HueRoom;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import lombok.extern.slf4j.Slf4j;
import org.gregochr.liminal.model.HueDevice;
import org.gregochr.liminal.model.PlaybackConfig;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Philips Hue control for a user's rooms: on and off, brightness and fades. */
@Service
@Slf4j
public class HueService {

    /**
     * Upper bound on any single Hue bridge call.
     *
     * <p>This is the ONLY timeout Hue calls get, and it deliberately bounds the whole call
     * rather than its connect and read phases separately.
     *
     * <p>hue-java-client builds its {@code HttpClient} internally with no connect timeout, and
     * {@code java.net.http} has no client-level read timeout at all — that is per request, and
     * the requests are built inside the library. Neither phase can be configured from here
     * without reproducing the library's trust-all {@code SSLContext} in our own source, which
     * imports an insecure TLS practice into scanned code to buy a second layer of something
     * this already guarantees. Bounding the call covers both phases at once.
     *
     * <p>Short on purpose. These calls sit inline in the wake ramp between volume steps, and
     * losing the lights is always preferable to delaying the alarm.
     */
    static final Duration CALL_TIMEOUT = Duration.ofSeconds(4);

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

    /** Lists the rooms the user's bridge offers. */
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

    /**
     * Sets brightness on every grouped light, then throws {@link HueCommandException} if any
     * of them failed.
     *
     * <p>The throw is for the {@code hue} circuit breaker, which wraps this method: the
     * client reports failure as {@code false}, and a normal return would be recorded as a
     * success. Every light is still attempted before throwing — one dead room must not
     * darken the others. <strong>Callers must catch</strong>: a missed light command must
     * never interrupt a wake or sleep flow.
     */
    @CircuitBreaker(name = "hue")
    public void setBrightness(List<String> groupedLightIds, int brightness, PlaybackConfig config) {
        if (!isConfigured(config) || !config.isHueEnabled() || groupedLightIds == null || groupedLightIds.isEmpty()) {
            return;
        }
        HueBridgeClient client = createClient(config);
        List<String> failed = new ArrayList<>();
        for (String id : groupedLightIds) {
            // Bounded per light, not per batch: one unresponsive group must not consume the
            // whole budget and starve the rest.
            boolean ok = callWithTimeout("setBrightness roomId=" + id,
                    () -> client.setBrightness(id, brightness), false);
            if (!ok) {
                log.warn("Hue setBrightness failed — roomId={}, brightness={}", id, brightness);
                failed.add(id);
            }
        }
        if (!failed.isEmpty()) {
            throw new HueCommandException("setBrightness", failed);
        }
    }

    /** As {@link #setBrightness}: attempts every light, then throws if any failed. Callers must catch. */
    @CircuitBreaker(name = "hue")
    public void setOn(List<String> groupedLightIds, boolean on, PlaybackConfig config) {
        if (!isConfigured(config) || !config.isHueEnabled() || groupedLightIds == null || groupedLightIds.isEmpty()) {
            return;
        }
        HueBridgeClient client = createClient(config);
        List<String> failed = new ArrayList<>();
        for (String id : groupedLightIds) {
            boolean ok = callWithTimeout("setOn roomId=" + id,
                    () -> client.setOn(id, on), false);
            if (!ok) {
                log.warn("Hue setOn failed — roomId={}, on={}", id, on);
                failed.add(id);
            }
        }
        if (!failed.isEmpty()) {
            throw new HueCommandException("setOn", failed);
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

    /** Tells whether the user's settings hold a bridge address and an application key. */
    public boolean isConfigured(PlaybackConfig config) {
        return config.getHueBridgeIp() != null && !config.getHueBridgeIp().isBlank()
                && config.getHueAppKey() != null && !config.getHueAppKey().isBlank();
    }

    // Package-private for testing — HueBridgeClient.create is static and cannot be stubbed.
    HueBridgeClient createClient(PlaybackConfig config) {
        return HueBridgeClient.create(config.getHueBridgeIp(), config.getHueAppKey());
    }
}
