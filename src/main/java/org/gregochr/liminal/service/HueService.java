package org.gregochr.liminal.service;

import gregochr.hue.client.HueBridgeClient;
import gregochr.hue.client.HueRoom;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import lombok.extern.slf4j.Slf4j;
import org.gregochr.liminal.model.HueDevice;
import org.gregochr.liminal.model.PlaybackConfig;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
@Slf4j
public class HueService {

    @CircuitBreaker(name = "hue")
    public List<HueDevice> getAvailableRooms(PlaybackConfig config) {
        if (!isConfigured(config)) {
            return List.of();
        }
        List<HueRoom> rooms = createClient(config).getRooms();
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
            boolean ok = client.setBrightness(id, brightness);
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
            boolean ok = client.setOn(id, on);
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

    // Package-private for testing — HueBridgeClient.create is static and cannot be stubbed.
    HueBridgeClient createClient(PlaybackConfig config) {
        return HueBridgeClient.create(config.getHueBridgeIp(), config.getHueAppKey());
    }
}
