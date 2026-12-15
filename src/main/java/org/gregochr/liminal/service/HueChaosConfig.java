package org.gregochr.liminal.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * In-memory chaos injection state for the Philips Hue integration.
 *
 * <p>All state is volatile / thread-safe and is never persisted. A restart
 * clears all chaos. Only wired into the Hue fade path — real Sonos operations
 * are unaffected.
 *
 * <p>Every injected failure logs at WARN with a {@code [CHAOS]} prefix so it
 * is immediately distinguishable from real failures in log output.
 */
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
@Component
@Slf4j
public class HueChaosConfig {

    private volatile double stepFailureRate = 0.0;
    private final AtomicInteger failNextSteps = new AtomicInteger(0);
    private volatile Instant bridgeUnreachableUntil = Instant.MIN;
    private volatile boolean authKilled = false;
    private volatile boolean ctRejected = false;

    // -- Step failure rate --

    /** Sets the probability, clamped to 0 to 1, that a Hue step fails. */
    public void setStepFailureRate(double rate) {
        this.stepFailureRate = Math.max(0, Math.min(1, rate));
        log.warn("[CHAOS] Hue step failure rate set — rate={}%", Math.round(stepFailureRate * 100));
    }

    public double getStepFailureRate() {
        return stepFailureRate;
    }

    /** Rolls the dice against the configured step failure rate. */
    public boolean shouldFailByRate() {
        if (stepFailureRate > 0 && ThreadLocalRandom.current().nextDouble() < stepFailureRate) {
            log.warn("[CHAOS] Hue step failed — random, rate={}%", Math.round(stepFailureRate * 100));
            return true;
        }
        return false;
    }

    // -- Fail next N --

    /** Makes the next given number of Hue steps fail. */
    public void setFailNextSteps(int steps) {
        failNextSteps.set(steps);
        log.warn("[CHAOS] Hue fail-next set — steps={}", steps);
    }

    public int getFailNextSteps() {
        return failNextSteps.get();
    }

    /** Consumes one of the forced failures, returning whether this step must fail. */
    public boolean shouldFailNext() {
        if (failNextSteps.get() > 0) {
            int remaining = failNextSteps.decrementAndGet();
            log.warn("[CHAOS] Hue step failed — fail-next, remaining={}", remaining);
            return true;
        }
        return false;
    }

    // -- Bridge unreachable --

    /** Makes the bridge look unreachable for the given number of seconds. */
    public void setBridgeUnreachable(int durationSeconds) {
        bridgeUnreachableUntil = Instant.now().plusSeconds(durationSeconds);
        log.warn("[CHAOS] Hue bridge unreachable for {}s", durationSeconds);
    }

    public boolean isBridgeUnreachable() {
        return Instant.now().isBefore(bridgeUnreachableUntil);
    }

    // -- Auth killed --

    /** Makes Hue calls fail as if the application key had been revoked. */
    public void killAuth() {
        authKilled = true;
        log.warn("[CHAOS] Hue auth killed");
    }

    public boolean isAuthKilled() {
        return authKilled;
    }

    // -- CT rejection --

    /** Sets whether the bridge rejects colour-temperature commands. */
    public void setCTRejected(boolean rejected) {
        ctRejected = rejected;
        if (rejected) {
            log.warn("[CHAOS] Hue CT rejection active");
        } else {
            log.info("[CHAOS] Hue CT rejection cleared");
        }
    }

    public boolean isCtRejected() {
        return ctRejected;
    }

    // -- Combined shouldFail (priority: unreachable → fail-next → rate) --

    /** Tells whether this Hue step must fail, for any injected reason. */
    public boolean shouldFail() {
        if (isBridgeUnreachable()) {
            log.warn("[CHAOS] Hue step failed — bridge unreachable");
            return true;
        }
        if (isAuthKilled()) {
            log.warn("[CHAOS] Hue step failed — auth killed");
            return true;
        }
        if (shouldFailNext()) {
            return true;
        }
        if (shouldFailByRate()) {
            return true;
        }
        return false;
    }

    // -- Any active --

    public boolean isAnyActive() {
        return stepFailureRate > 0
                || failNextSteps.get() > 0
                || Instant.now().isBefore(bridgeUnreachableUntil)
                || authKilled
                || ctRejected;
    }

    // -- Clear all --

    /** Clears every injected Hue fault. */
    public void clearAll() {
        stepFailureRate = 0.0;
        failNextSteps.set(0);
        bridgeUnreachableUntil = Instant.MIN;
        authKilled = false;
        ctRejected = false;
        log.info("[CHAOS] Hue chaos cleared");
    }
}
