package org.gregochr.liminal.controller;

import org.gregochr.liminal.service.ChaosConfig;
import org.gregochr.liminal.service.HueChaosConfig;
import org.gregochr.liminal.service.HueService;
import org.gregochr.liminal.service.PlaybackConfigService;
import org.gregochr.liminal.service.SonosEventService;
import org.gregochr.liminal.service.SonosPlaybackService;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * Fault-injection tooling. <strong>Not present in production.</strong>
 *
 * <p>{@code @Profile("!prod")} rather than {@code @Profile("dev")} on purpose: local
 * development runs with no profile active, so requiring "dev" would silently remove the
 * Test Bench from the one environment it exists for.
 *
 * <p>Absence beats a role check. These endpoints deliberately break alarms — kill-token,
 * network-blackout, drop-playback — and they sat behind nothing but {@code /api/**} →
 * {@code authenticated()} on an app with open registration reachable from the internet.
 * Any account could sabotage live alarms. A guard can be misconfigured; a bean that does
 * not exist cannot.
 */
@Profile("!prod")
@RestController
@RequestMapping("/api/test-bench/chaos")
public class ChaosController {

    private final ChaosConfig chaosConfig;
    private final HueChaosConfig hueChaosConfig;
    private final SonosEventService sonosEventService;
    private final SonosPlaybackService sonosPlaybackService;
    private final HueService hueService;
    private final PlaybackConfigService configService;

    /** Creates the controller with the fault-injection switches and the services they act on. */
    public ChaosController(ChaosConfig chaosConfig,
                           HueChaosConfig hueChaosConfig,
                           SonosEventService sonosEventService,
                           SonosPlaybackService sonosPlaybackService,
                           HueService hueService,
                           PlaybackConfigService configService) {
        this.chaosConfig = chaosConfig;
        this.hueChaosConfig = hueChaosConfig;
        this.sonosEventService = sonosEventService;
        this.sonosPlaybackService = sonosPlaybackService;
        this.hueService = hueService;
        this.configService = configService;
    }

    // -- Sonos chaos --

    /** Sets the probability that a Sonos volume step fails. */
    @PostMapping("/failure-rate")
    public ResponseEntity<Void> setFailureRate(@RequestBody Map<String, Double> body) {
        chaosConfig.setFailureRate(body.getOrDefault("rate", 0.0));
        return ResponseEntity.ok().build();
    }

    /** Makes the next given number of Sonos steps fail. */
    @PostMapping("/fail-next")
    public ResponseEntity<Void> setFailNext(@RequestBody Map<String, Integer> body) {
        chaosConfig.setFailNextSteps(body.getOrDefault("steps", 0));
        return ResponseEntity.ok().build();
    }

    /** Pauses the given Sonos devices, simulating playback dropping out. */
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

    /** Makes Sonos calls fail as if the refresh token had been revoked. */
    @PostMapping("/kill-token")
    public ResponseEntity<Void> killToken() {
        chaosConfig.killToken();
        return ResponseEntity.ok().build();
    }

    /** Fails every Sonos call for the given number of seconds. */
    @PostMapping("/network-blackout")
    public ResponseEntity<Void> networkBlackout(@RequestBody Map<String, Integer> body) {
        chaosConfig.setNetworkBlackout(body.getOrDefault("durationSeconds", 30));
        return ResponseEntity.ok().build();
    }

    /** Rejects incoming Sonos callbacks for the given number of seconds. */
    @PostMapping("/block-callbacks")
    public ResponseEntity<Void> blockCallbacks(@RequestBody Map<String, Integer> body) {
        sonosEventService.blockCallbacks(body.getOrDefault("durationSeconds", 300));
        return ResponseEntity.ok().build();
    }

    // -- Hue chaos --

    /** Sets the probability that a Hue fade step fails. */
    @PostMapping("/hue/step-failure-rate")
    public ResponseEntity<Void> hueSetStepFailureRate(@RequestBody Map<String, Double> body) {
        hueChaosConfig.setStepFailureRate(body.getOrDefault("rate", 0.0));
        return ResponseEntity.ok().build();
    }

    /** Makes the next given number of Hue steps fail. */
    @PostMapping("/hue/fail-next")
    public ResponseEntity<Void> hueFailNext(@RequestBody Map<String, Integer> body) {
        hueChaosConfig.setFailNextSteps(body.getOrDefault("steps", 0));
        return ResponseEntity.ok().build();
    }

    /** Makes the Hue bridge look unreachable for the given number of seconds. */
    @PostMapping("/hue/bridge-unreachable")
    public ResponseEntity<Void> hueBridgeUnreachable(@RequestBody Map<String, Integer> body) {
        hueChaosConfig.setBridgeUnreachable(body.getOrDefault("seconds", 60));
        return ResponseEntity.ok().build();
    }

    /** Makes Hue calls fail as if the application key had been revoked. */
    @PostMapping("/hue/kill-auth")
    public ResponseEntity<Void> hueKillAuth() {
        hueChaosConfig.killAuth();
        return ResponseEntity.ok().build();
    }

    /** Toggles whether the bridge rejects colour-temperature commands. */
    @PostMapping("/hue/reject-ct")
    public ResponseEntity<Void> hueRejectCt() {
        hueChaosConfig.setCTRejected(!hueChaosConfig.isCtRejected());
        return ResponseEntity.ok().build();
    }

    /** Simulates someone changing a user's lights by hand during a fade. */
    @PostMapping("/hue/external-override")
    public ResponseEntity<Void> hueExternalOverride(@RequestBody Map<String, Long> body) {
        Long userId = body.get("userId");
        if (userId == null) {
            return ResponseEntity.badRequest().build();
        }
        configService.findConfig(userId).ifPresent(config ->
                hueService.sendExternalOverride(config));
        return ResponseEntity.ok().build();
    }

    /** Clears every Hue fault. */
    @DeleteMapping("/hue")
    public ResponseEntity<Void> clearHueChaos() {
        hueChaosConfig.clearAll();
        return ResponseEntity.ok().build();
    }

    // -- Clear all (Sonos + Hue) --

    /** Clears every Sonos and Hue fault. */
    @DeleteMapping
    public ResponseEntity<Void> clearAll() {
        chaosConfig.clearAll();
        hueChaosConfig.clearAll();
        sonosEventService.clearChaos();
        return ResponseEntity.ok().build();
    }

    // -- Status --

    @GetMapping
    public Map<String, Object> getStatus() {
        return Map.of(
                "failureRate", chaosConfig.getFailureRate(),
                "failNextSteps", chaosConfig.getFailNextSteps(),
                "tokenKilled", chaosConfig.isTokenKilled(),
                "networkBlackedOut", chaosConfig.isNetworkBlackedOut(),
                "callbacksBlocked", sonosEventService.isCallbackBlocked(),
                "anyActive", chaosConfig.isAnyActive() || sonosEventService.isCallbackBlocked()
                        || hueChaosConfig.isAnyActive(),
                "hue", Map.of(
                        "stepFailureRate", hueChaosConfig.getStepFailureRate(),
                        "failNextSteps", hueChaosConfig.getFailNextSteps(),
                        "bridgeUnreachable", hueChaosConfig.isBridgeUnreachable(),
                        "authKilled", hueChaosConfig.isAuthKilled(),
                        "ctRejected", hueChaosConfig.isCtRejected(),
                        "anyActive", hueChaosConfig.isAnyActive()
                )
        );
    }
}
