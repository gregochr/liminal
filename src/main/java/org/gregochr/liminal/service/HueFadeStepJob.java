package org.gregochr.liminal.service;

import gregochr.hue.client.HueBridgeClient;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.gregochr.liminal.model.PlaybackConfig;
import org.gregochr.liminal.repository.PlaybackConfigRepository;
import lombok.extern.slf4j.Slf4j;
import org.quartz.JobDataMap;
import org.quartz.JobExecutionContext;
import org.quartz.JobExecutionException;
import org.springframework.lang.Nullable;
import org.springframework.scheduling.quartz.QuartzJobBean;

import java.util.Arrays;
import java.util.List;

/**
 * Quartz job that executes a single step of a Dusk light fade.
 *
 * <p>Job data keys (stored in the {@link JobDataMap}):
 * <ul>
 *   <li>{@code userId}           — owner; the bridge IP and app key are resolved from their
 *                                  {@code PlaybackConfig} at execution time</li>
 *   <li>{@code groupedLightIds}  — comma-separated list of grouped_light resource IDs</li>
 *   <li>{@code brightness}       — target brightness 1–254 (0 signals the "off" step)</li>
 *   <li>{@code colorTempMireds}  — target colour temperature in mireds</li>
 *   <li>{@code transitionDs}     — transition duration in deciseconds</li>
 * </ul>
 *
 * <p>The Hue credential is deliberately absent from the job data. Quartz serialises the
 * {@link JobDataMap} into {@code QRTZ_JOB_DETAILS.JOB_DATA} under a JDBC job store, so
 * storing the app key here would put it in the database in plaintext. Resolving it per
 * execution also means a bridge IP or key changed mid-fade takes effect on the next step.
 *
 * <p>When {@code brightness} is 0 the job calls {@link HueBridgeClient#turnGroupLightOff}
 * instead of {@link HueBridgeClient#setGroupLightState}.
 * Failures are logged and swallowed — a missed Hue step must never interrupt the sleep flow.
 */
@Slf4j
public class HueFadeStepJob extends QuartzJobBean {

    // Nullable: the chaos beans are @Profile("!prod"), so this is absent in production. Every
    // use below is already null-guarded, which is what makes removing the machinery from the
    // production context safe rather than a startup failure.
    @Nullable
    private final HueChaosConfig hueChaosConfig;

    private final CircuitBreakerRegistry circuitBreakerRegistry;

    private final PlaybackConfigRepository configRepository;

    private final HueBridgeClientFactory clientFactory;

    /**
     * Creates the job. Quartz creates a fresh instance per firing through Spring Boot's job factory,
     * which resolves these arguments from the application context ({@code HueFadeStepJobFiringIT}
     * proves a real firing gets them).
     *
     * @param circuitBreakerRegistry the registry holding the "hue" breaker
     * @param configRepository       where the Hue credential is read from at each firing
     * @param clientFactory          how the bridge client is created
     * @param hueChaosConfig         the fault-injection switches, or null where they are not deployed
     */
    public HueFadeStepJob(CircuitBreakerRegistry circuitBreakerRegistry,
                          PlaybackConfigRepository configRepository,
                          HueBridgeClientFactory clientFactory,
                          @Nullable HueChaosConfig hueChaosConfig) {
        this.circuitBreakerRegistry = circuitBreakerRegistry;
        this.configRepository = configRepository;
        this.clientFactory = clientFactory;
        this.hueChaosConfig = hueChaosConfig;
    }

    public static final String KEY_USER_ID           = "userId";
    public static final String KEY_GROUPED_LIGHT_IDS = "groupedLightIds";
    public static final String KEY_BRIGHTNESS        = "brightness";
    public static final String KEY_COLOR_TEMP_MIREDS = "colorTempMireds";
    public static final String KEY_TRANSITION_DS     = "transitionDs";

    @Override
    protected void executeInternal(JobExecutionContext ctx) throws JobExecutionException {
        JobDataMap data = ctx.getMergedJobDataMap();

        Long userId            = data.containsKey(KEY_USER_ID) ? data.getLong(KEY_USER_ID) : null;
        String groupedLightIds = data.getString(KEY_GROUPED_LIGHT_IDS);
        int brightness         = data.getIntValue(KEY_BRIGHTNESS);
        int colorTempMireds    = data.getIntValue(KEY_COLOR_TEMP_MIREDS);
        int transitionDs       = data.getIntValue(KEY_TRANSITION_DS);

        // Resolved per execution rather than carried in job data — see the class javadoc.
        PlaybackConfig config = (userId != null && configRepository != null)
                ? configRepository.findByUserId(userId).orElse(null)
                : null;
        String bridgeIp = config != null ? config.getHueBridgeIp() : null;
        String appKey   = config != null ? config.getHueAppKey()   : null;

        if (bridgeIp == null || appKey == null || groupedLightIds == null) {
            log.warn("HueFadeStepJob skipped — missing Hue config "
                            + "(userId={}, bridgeIp={}, appKey={}, groupedLightIds={})",
                    userId, bridgeIp, appKey != null ? "***" : null, groupedLightIds);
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
                // The client reports failure as false, not by throwing, so an unchecked return
                // would let the breaker record every failed step as a success. Throwing here,
                // inside executeRunnable, is what lets it see them; the catch below stops that
                // exception at this step, as the class contract requires.
                cb.executeRunnable(() -> {
                    boolean ok;
                    if (brightness == 0) {
                        ok = client.turnGroupLightOff(glIdFinal, transitionDs);
                        log.debug("Hue fade — off, glId={}, transition={}ds", glIdFinal, transitionDs);
                    } else if (rejectCt) {
                        // Chaos: strip colour temperature — send brightness only
                        int brightnessPct = Math.round(brightness * 100f / 254);
                        ok = client.setBrightness(glIdFinal, brightnessPct);
                        log.warn("[CHAOS] Hue CT rejected — glId={}, brightness-only={}%", glIdFinal, brightnessPct);
                    } else {
                        ok = client.setGroupLightState(glIdFinal, brightness, colorTempMireds, transitionDs);
                        log.debug("Hue fade — bri={}, ct={}mir, glId={}, transition={}ds",
                                brightness, colorTempMireds, glIdFinal, transitionDs);
                    }
                    if (!ok) {
                        throw new HueCommandException("fade step", List.of(glIdFinal));
                    }
                });
            } catch (CallNotPermittedException e) {
                log.warn("Hue CB open — glId={}, bri={}, skipping step", glId, brightness);
            } catch (Exception e) {
                log.warn("Hue fade step failed — glId={}, bri={}: {}", glId, brightness, e.getMessage());
            }
        }
    }

    // Package-private so unit tests can hand the job a mock client directly.
    HueBridgeClient createClient(String bridgeIp, String appKey) {
        return clientFactory.create(bridgeIp, appKey);
    }
}
