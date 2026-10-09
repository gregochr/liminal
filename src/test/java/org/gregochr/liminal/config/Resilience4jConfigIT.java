package org.gregochr.liminal.config;

import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.core.IntervalBiFunction;
import io.github.resilience4j.core.functions.Either;
import io.github.resilience4j.retry.RetryConfig;
import io.github.resilience4j.retry.RetryRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.time.Duration;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pins what Resilience4j <em>actually resolved</em> from {@code application.yml}, not what
 * the YAML appears to say.
 *
 * <p>The distinction is the reason this class exists. For months the {@code spotify} retry
 * declared {@code exponential-backoff-multiplier: 2} and {@code randomized-wait-factor: 0.2}
 * but not the {@code enable-exponential-backoff} / {@code enable-randomized-wait} flags that
 * switch those modes on. Resilience4j ignores the tuning values silently when the flags are
 * absent and falls back to a fixed {@code wait-duration}, so every retry fired at a flat
 * 500ms. No behavioural test can see that: three attempts happen either way. Only the wait
 * between them differs, so the wait is what is asserted here.
 *
 * <p>Expected values are literals, deliberately independent of the YAML, so changing the
 * config without changing this test is a failure rather than a tautology.
 */
@SpringBootTest
@ActiveProfiles("test")
class Resilience4jConfigIT {

    /**
     * Evaluations per attempt number. At attempt 1 the jitter band holds 201 distinct
     * millisecond values, so 200 samples yield roughly 126 distinct ones. The chance that a
     * working jitter produces fewer than {@link #MIN_DISTINCT} is far below any realistic
     * flake rate, while a missing jitter produces exactly one.
     */
    private static final int SAMPLES = 200;
    private static final int MIN_DISTINCT = 20;

    @Autowired private RetryRegistry retryRegistry;
    @Autowired private CircuitBreakerRegistry circuitBreakerRegistry;

    private long waitFor(int attempt) {
        RetryConfig config = retryRegistry.retry("spotify").getRetryConfig();
        IntervalBiFunction<Object> interval = config.getIntervalBiFunction();
        return interval.apply(attempt, Either.left(new RuntimeException("transient"))).longValue();
    }

    private List<Long> sample(int attempt) {
        return LongStream.generate(() -> waitFor(attempt)).limit(SAMPLES).boxed().toList();
    }

    @Test
    void spotifyRetryIsStillThreeAttempts() {
        // Pins the premise of the bands below: with 3 attempts there are exactly two waits,
        // retry 1 (attempt number 1) and retry 2 (attempt number 2).
        assertThat(retryRegistry.retry("spotify").getRetryConfig().getMaxAttempts()).isEqualTo(3);
    }

    @Test
    void firstRetryWaitsWithinTwentyPercentOfBaseWait() {
        // 500ms +/- 20% -> [400, 600]
        assertThat(sample(1)).allSatisfy(w -> assertThat(w).isBetween(400L, 600L));
    }

    @Test
    void secondRetryWaitsWithinTwentyPercentOfDoubleTheBaseWait() {
        // 500ms * 2 +/- 20% -> [800, 1200]. A flat 500ms wait lands outside this band.
        assertThat(sample(2)).allSatisfy(w -> assertThat(w).isBetween(800L, 1200L));
    }

    @Test
    void theBackoffKeepsDoublingBeyondTheConfiguredAttempts() {
        // Not reachable with max-attempts 3, but it proves the multiplier is applied
        // geometrically rather than as a one-off step: 500ms * 4 +/- 20% -> [1600, 2400].
        assertThat(sample(3)).allSatisfy(w -> assertThat(w).isBetween(1600L, 2400L));
    }

    @Test
    void everyWaitIsStrictlyLongerThanEveryWaitBeforeIt() {
        // The bands do not overlap: retry 1 tops out at 500 * 1.2 = 600 and retry 2 bottoms
        // out at 1000 * 0.8 = 800 (and 1200 < 1600 for the next), so strict ordering holds
        // for every sample regardless of where the jitter lands -- no flake is possible.
        List<Long> first = sample(1);
        List<Long> second = sample(2);
        List<Long> third = sample(3);

        assertThat(Collections.min(second)).isGreaterThan(Collections.max(first));
        assertThat(Collections.min(third)).isGreaterThan(Collections.max(second));
    }

    @Test
    void jitterIsActuallyAppliedSoRepeatedAttemptsDoNotWaitIdentically() {
        for (int attempt = 1; attempt <= 3; attempt++) {
            Set<Long> distinct = new HashSet<>(sample(attempt));

            assertThat(distinct)
                    .as("distinct waits over %d evaluations of attempt %d", SAMPLES, attempt)
                    .hasSizeGreaterThanOrEqualTo(MIN_DISTINCT);
        }
    }

    @Test
    void sonosBreakerCountsACallSlowerThanTenSecondsAsSlowAndTripsAtEightyPercent() {
        CircuitBreakerConfig config = circuitBreakerRegistry.circuitBreaker("sonos")
                .getCircuitBreakerConfig();

        assertThat(config.getSlowCallDurationThreshold()).isEqualTo(Duration.ofSeconds(10));
        assertThat(config.getSlowCallRateThreshold()).isEqualTo(80.0f);
    }

    @Test
    void hueBreakerCountsACallSlowerThanFiveSecondsAsSlowAndTripsAtEightyPercent() {
        CircuitBreakerConfig config = circuitBreakerRegistry.circuitBreaker("hue")
                .getCircuitBreakerConfig();

        assertThat(config.getSlowCallDurationThreshold()).isEqualTo(Duration.ofSeconds(5));
        assertThat(config.getSlowCallRateThreshold()).isEqualTo(80.0f);
    }

    @Test
    void spotifyBreakerSetsNoSlowCallThresholdSoSlowCallsNeverTripIt() {
        // Documents the library defaults rather than endorsing them: with no thresholds
        // configured the rate is 100%, so the spotify breaker only ever opens on failures.
        CircuitBreakerConfig config = circuitBreakerRegistry.circuitBreaker("spotify")
                .getCircuitBreakerConfig();

        assertThat(config.getSlowCallRateThreshold()).isEqualTo(100.0f);
        assertThat(config.getSlowCallDurationThreshold()).isEqualTo(Duration.ofSeconds(60));
    }
}
