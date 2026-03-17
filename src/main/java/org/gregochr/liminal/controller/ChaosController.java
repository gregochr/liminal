package org.gregochr.liminal.controller;

import org.gregochr.liminal.service.ChaosConfig;
import org.gregochr.liminal.service.SonosEventService;
import org.gregochr.liminal.service.SonosPlaybackService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/test-bench/chaos")
public class ChaosController {

    private final ChaosConfig chaosConfig;
    private final SonosEventService sonosEventService;
    private final SonosPlaybackService sonosPlaybackService;

    public ChaosController(ChaosConfig chaosConfig,
                           SonosEventService sonosEventService,
                           SonosPlaybackService sonosPlaybackService) {
        this.chaosConfig = chaosConfig;
        this.sonosEventService = sonosEventService;
        this.sonosPlaybackService = sonosPlaybackService;
    }

    @PostMapping("/failure-rate")
    public ResponseEntity<Void> setFailureRate(@RequestBody Map<String, Double> body) {
        chaosConfig.setFailureRate(body.getOrDefault("rate", 0.0));
        return ResponseEntity.ok().build();
    }

    @PostMapping("/fail-next")
    public ResponseEntity<Void> setFailNext(@RequestBody Map<String, Integer> body) {
        chaosConfig.setFailNextSteps(body.getOrDefault("steps", 0));
        return ResponseEntity.ok().build();
    }

    @PostMapping("/drop-playback")
    public ResponseEntity<Void> dropPlayback(@RequestBody Map<String, Object> body) {
        @SuppressWarnings("unchecked")
        List<String> deviceIds = (List<String>) body.get("deviceIds");
        String deviceType = (String) body.getOrDefault("deviceType", "SONOS");
        if (deviceIds != null && !deviceIds.isEmpty()) {
            if ("SONOS".equalsIgnoreCase(deviceType)) {
                var config = sonosEventService.getAnyActiveConfig();
                if (config != null) {
                    sonosPlaybackService.pause(deviceIds, config);
                }
            }
        }
        return ResponseEntity.ok().build();
    }

    @PostMapping("/kill-token")
    public ResponseEntity<Void> killToken() {
        chaosConfig.killToken();
        return ResponseEntity.ok().build();
    }

    @PostMapping("/network-blackout")
    public ResponseEntity<Void> networkBlackout(@RequestBody Map<String, Integer> body) {
        chaosConfig.setNetworkBlackout(body.getOrDefault("durationSeconds", 30));
        return ResponseEntity.ok().build();
    }

    @PostMapping("/block-callbacks")
    public ResponseEntity<Void> blockCallbacks(@RequestBody Map<String, Integer> body) {
        sonosEventService.blockCallbacks(body.getOrDefault("durationSeconds", 300));
        return ResponseEntity.ok().build();
    }

    @DeleteMapping
    public ResponseEntity<Void> clearAll() {
        chaosConfig.clearAll();
        sonosEventService.clearChaos();
        return ResponseEntity.ok().build();
    }

    @GetMapping
    public Map<String, Object> getStatus() {
        return Map.of(
                "failureRate", chaosConfig.getFailureRate(),
                "failNextSteps", chaosConfig.getFailNextSteps(),
                "tokenKilled", chaosConfig.isTokenKilled(),
                "networkBlackedOut", chaosConfig.isNetworkBlackedOut(),
                "callbacksBlocked", sonosEventService.isCallbackBlocked(),
                "anyActive", chaosConfig.isAnyActive() || sonosEventService.isCallbackBlocked()
        );
    }
}
