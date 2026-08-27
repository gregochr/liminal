package org.gregochr.liminal.service;

import gregochr.hue.client.HueBridgeClient;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;
import org.quartz.JobDataMap;
import org.quartz.JobExecutionContext;
import org.quartz.JobExecutionException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.quartz.QuartzJobBean;

import java.util.Arrays;
import java.util.List;

/**
 * Quartz job that executes a single step of a Dusk light fade.
 *
 * <p>Job data keys (all strings stored in the {@link JobDataMap}):
 * <ul>
 *   <li>{@code bridgeIp}         — Hue bridge IP address</li>
 *   <li>{@code appKey}           — hue-application-key</li>
 *   <li>{@code groupedLightIds}  — comma-separated list of grouped_light resource IDs</li>
 *   <li>{@code brightness}       — target brightness 1–254 (0 signals the "off" step)</li>
 *   <li>{@code colorTempMireds}  — target colour temperature in mireds</li>
 *   <li>{@code transitionDs}     — transition duration in deciseconds</li>
 * </ul>
 *
 * <p>When {@code brightness} is 0 the job calls {@link HueBridgeClient#turnGroupLightOff}
 * instead of {@link HueBridgeClient#setGroupLightState}.
 * Failures are logged and swallowed — a missed Hue step must never interrupt the sleep flow.
 */
@Slf4j
public class HueFadeStepJob extends QuartzJobBean {

    @Autowired @Setter
    private HueChaosConfig hueChaosConfig;

    @Autowired @Setter
    private CircuitBreakerRegistry circuitBreakerRegistry;

    public static final String KEY_BRIDGE_IP         = "bridgeIp";
    public static final String KEY_APP_KEY           = "appKey";
    public static final String KEY_GROUPED_LIGHT_IDS = "groupedLightIds";
    public static final String KEY_BRIGHTNESS        = "brightness";
    public static final String KEY_COLOR_TEMP_MIREDS = "colorTempMireds";
    public static final String KEY_TRANSITION_DS     = "transitionDs";

    @Override
    protected void executeInternal(JobExecutionContext ctx) throws JobExecutionException {
        JobDataMap data = ctx.getMergedJobDataMap();

        String bridgeIp        = data.getString(KEY_BRIDGE_IP);
        String appKey          = data.getString(KEY_APP_KEY);
        String groupedLightIds = data.getString(KEY_GROUPED_LIGHT_IDS);
        int brightness         = data.getIntValue(KEY_BRIGHTNESS);
        int colorTempMireds    = data.getIntValue(KEY_COLOR_TEMP_MIREDS);
        int transitionDs       = data.getIntValue(KEY_TRANSITION_DS);

        if (bridgeIp == null || appKey == null || groupedLightIds == null) {
            log.warn("HueFadeStepJob skipped — missing job data (bridgeIp={}, appKey={}, groupedLightIds={})",
                    bridgeIp, appKey != null ? "***" : null, groupedLightIds);
            return;
        }

        List<String> ids = Arrays.stream(groupedLightIds.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();

        HueBridgeClient client = createClient(bridgeIp, appKey);
        boolean rejectCt = hueChaosConfig != null && hueChaosConfig.isCtRejected();
        CircuitBreaker cb = circuitBreakerRegistry != null
                ? circuitBreakerRegistry.circuitBreaker("hue")
                : CircuitBreaker.ofDefaults("hue-fallback");

        for (String glId : ids) {
            try {
                // Chaos: fail entire step before touching the bridge
                if (hueChaosConfig != null && hueChaosConfig.shouldFail()) {
                    continue;
                }

                final String glIdFinal = glId;
                cb.executeRunnable(() -> {
                    if (brightness == 0) {
                        client.turnGroupLightOff(glIdFinal, transitionDs);
                        log.debug("Hue fade — off, glId={}, transition={}ds", glIdFinal, transitionDs);
                    } else if (rejectCt) {
                        // Chaos: strip colour temperature — send brightness only
                        int brightnessPct = Math.round(brightness * 100f / 254);
                        client.setBrightness(glIdFinal, brightnessPct);
                        log.warn("[CHAOS] Hue CT rejected — glId={}, brightness-only={}%", glIdFinal, brightnessPct);
                    } else {
                        client.setGroupLightState(glIdFinal, brightness, colorTempMireds, transitionDs);
                        log.debug("Hue fade — bri={}, ct={}mir, glId={}, transition={}ds",
                                brightness, colorTempMireds, glIdFinal, transitionDs);
                    }
                });
            } catch (CallNotPermittedException e) {
                log.warn("Hue CB open — glId={}, bri={}, skipping step", glId, brightness);
            } catch (Exception e) {
                log.warn("Hue fade step failed — glId={}, bri={}: {}", glId, brightness, e.getMessage());
            }
        }
    }

    // Package-private for testing — HueBridgeClient.create is static and cannot be stubbed.
    HueBridgeClient createClient(String bridgeIp, String appKey) {
        return HueBridgeClient.create(bridgeIp, appKey);
    }
}
