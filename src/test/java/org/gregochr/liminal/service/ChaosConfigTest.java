package org.gregochr.liminal.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ChaosConfigTest {

    private ChaosConfig config;

    @BeforeEach
    void setUp() {
        config = new ChaosConfig();
    }

    @Test
    void initialState_nothingActive() {
        assertThat(config.isAnyActive()).isFalse();
        assertThat(config.shouldFail()).isFalse();
    }

    @Test
    void failureRate_failsAtConfiguredRate() {
        config.setFailureRate(1.0); // 100% — always fails
        assertThat(config.shouldFailByRate()).isTrue();
        assertThat(config.isAnyActive()).isTrue();
    }

    @Test
    void failureRate_neverFailsAtZero() {
        config.setFailureRate(0.0);
        // Run multiple times to be confident
        for (int i = 0; i < 100; i++) {
            assertThat(config.shouldFailByRate()).isFalse();
        }
    }

    @Test
    void failureRate_clampedTo0And1() {
        config.setFailureRate(-0.5);
        assertThat(config.getFailureRate()).isEqualTo(0.0);

        config.setFailureRate(1.5);
        assertThat(config.getFailureRate()).isEqualTo(1.0);
    }

    @Test
    void failNext_decrementsAndStops() {
        config.setFailNextSteps(3);
        assertThat(config.shouldFailNext()).isTrue();  // 2 remaining
        assertThat(config.shouldFailNext()).isTrue();  // 1 remaining
        assertThat(config.shouldFailNext()).isTrue();  // 0 remaining
        assertThat(config.shouldFailNext()).isFalse(); // done
    }

    @Test
    void failNext_getReturnsRemaining() {
        config.setFailNextSteps(5);
        assertThat(config.getFailNextSteps()).isEqualTo(5);
        config.shouldFailNext();
        assertThat(config.getFailNextSteps()).isEqualTo(4);
    }

    @Test
    void killToken_toggles() {
        assertThat(config.isTokenKilled()).isFalse();
        config.killToken();
        assertThat(config.isTokenKilled()).isTrue();
        config.restoreToken();
        assertThat(config.isTokenKilled()).isFalse();
    }

    @Test
    void networkBlackout_expiresAfterDuration() {
        config.setNetworkBlackout(0); // 0 seconds = immediate expiry
        assertThat(config.isNetworkBlackedOut()).isFalse();
    }

    @Test
    void networkBlackout_activeWithinDuration() {
        config.setNetworkBlackout(300); // 5 minutes
        assertThat(config.isNetworkBlackedOut()).isTrue();
        assertThat(config.isAnyActive()).isTrue();
    }

    @Test
    void clearAll_resetsEverything() {
        config.setFailureRate(0.5);
        config.setFailNextSteps(10);
        config.killToken();
        config.setNetworkBlackout(300);

        config.clearAll();

        assertThat(config.getFailureRate()).isEqualTo(0.0);
        assertThat(config.getFailNextSteps()).isEqualTo(0);
        assertThat(config.isTokenKilled()).isFalse();
        assertThat(config.isNetworkBlackedOut()).isFalse();
        assertThat(config.isAnyActive()).isFalse();
    }

    @Test
    void shouldFail_checksAllSourcesInPriority() {
        // Network blackout takes priority
        config.setNetworkBlackout(300);
        assertThat(config.shouldFail()).isTrue();

        config.clearAll();

        // Fail-next takes next priority
        config.setFailNextSteps(1);
        assertThat(config.shouldFail()).isTrue();
        assertThat(config.shouldFail()).isFalse(); // exhausted

        // Failure rate
        config.setFailureRate(1.0);
        assertThat(config.shouldFail()).isTrue();
    }
}
