package org.gregochr.liminal.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;

@Component
@Slf4j
public class ChaosConfig {

    private volatile double failureRate = 0.0;
    private final AtomicInteger failNextSteps = new AtomicInteger(0);
    private volatile boolean tokenKilled = false;
    private volatile Instant networkBlackoutUntil = Instant.MIN;

    // -- Failure rate --

    public void setFailureRate(double rate) {
        this.failureRate = Math.max(0, Math.min(1, rate));
        log.info("Chaos injected — type=volume-failure, rate={}%", Math.round(failureRate * 100));
    }

    public double getFailureRate() {
        return failureRate;
    }

    public boolean shouldFailByRate() {
        return failureRate > 0 && ThreadLocalRandom.current().nextDouble() < failureRate;
    }

    // -- Fail next N --

    public void setFailNextSteps(int steps) {
        failNextSteps.set(steps);
        log.info("Chaos injected — type=fail-next, steps={}", steps);
    }

    public int getFailNextSteps() {
        return failNextSteps.get();
    }

    public boolean shouldFailNext() {
        if (failNextSteps.get() > 0) {
            int remaining = failNextSteps.decrementAndGet();
            log.info("Chaos injected — type=fail-next, remaining={}", remaining);
            return true;
        }
        return false;
    }

    // -- Kill token --

    public void killToken() {
        tokenKilled = true;
        log.info("Chaos injected — type=kill-token");
    }

    public boolean isTokenKilled() {
        return tokenKilled;
    }

    public void restoreToken() {
        tokenKilled = false;
    }

    // -- Network blackout --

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

    public boolean shouldFail() {
        if (isNetworkBlackedOut()) return true;
        if (shouldFailNext()) return true;
        if (shouldFailByRate()) return true;
        return false;
    }

    // -- Clear all --

    public void clearAll() {
        failureRate = 0.0;
        failNextSteps.set(0);
        tokenKilled = false;
        networkBlackoutUntil = Instant.MIN;
        log.info("Chaos cleared");
    }
}
