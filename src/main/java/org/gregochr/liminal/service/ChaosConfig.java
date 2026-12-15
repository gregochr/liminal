package org.gregochr.liminal.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;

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
public class ChaosConfig {

    private volatile double failureRate = 0.0;
    private final AtomicInteger failNextSteps = new AtomicInteger(0);
    private volatile boolean tokenKilled = false;
    private volatile Instant networkBlackoutUntil = Instant.MIN;

    // -- Failure rate --

    /** Sets the probability, clamped to 0 to 1, that a Sonos step fails. */
    public void setFailureRate(double rate) {
        this.failureRate = Math.max(0, Math.min(1, rate));
        log.info("Chaos injected — type=volume-failure, rate={}%", Math.round(failureRate * 100));
    }

    public double getFailureRate() {
        return failureRate;
    }

    /** Rolls the dice against the configured failure rate. */
    public boolean shouldFailByRate() {
        return failureRate > 0 && ThreadLocalRandom.current().nextDouble() < failureRate;
    }

    // -- Fail next N --

    /** Makes the next given number of Sonos steps fail. */
    public void setFailNextSteps(int steps) {
        failNextSteps.set(steps);
        log.info("Chaos injected — type=fail-next, steps={}", steps);
    }

    public int getFailNextSteps() {
        return failNextSteps.get();
    }

    /** Consumes one of the forced failures, returning whether this step must fail. */
    public boolean shouldFailNext() {
        if (failNextSteps.get() > 0) {
            int remaining = failNextSteps.decrementAndGet();
            log.info("Chaos injected — type=fail-next, remaining={}", remaining);
            return true;
        }
        return false;
    }

    // -- Kill token --

    /** Makes Sonos calls fail as if the token had been revoked. */
    public void killToken() {
        tokenKilled = true;
        log.info("Chaos injected — type=kill-token");
    }

    public boolean isTokenKilled() {
        return tokenKilled;
    }

    /** Ends the simulated token revocation. */
    public void restoreToken() {
        tokenKilled = false;
    }

    // -- Network blackout --

    /** Fails every Sonos call for the given number of seconds. */
    public void setNetworkBlackout(int durationSeconds) {
        networkBlackoutUntil = Instant.now().plusSeconds(durationSeconds);
        log.info("Chaos injected — type=network-blackout, duration={}s", durationSeconds);
    }

    public boolean isNetworkBlackedOut() {
        return Instant.now().isBefore(networkBlackoutUntil);
    }

    // -- Any chaos active --

    public boolean isAnyActive() {
        return failureRate > 0
                || failNextSteps.get() > 0
                || tokenKilled
                || Instant.now().isBefore(networkBlackoutUntil);
    }

    /** Tells whether this Sonos step must fail: during a blackout, a forced failure or a rate-based roll. */
    public boolean shouldFail() {
        if (isNetworkBlackedOut()) {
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

    // -- Clear all --

    /** Clears every injected Sonos fault. */
    public void clearAll() {
        failureRate = 0.0;
        failNextSteps.set(0);
        tokenKilled = false;
        networkBlackoutUntil = Instant.MIN;
        log.info("Chaos cleared");
    }
}
