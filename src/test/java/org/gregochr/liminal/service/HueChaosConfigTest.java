package org.gregochr.liminal.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class HueChaosConfigTest {

    private HueChaosConfig config;

    @BeforeEach
    void setUp() {
        config = new HueChaosConfig();
    }

    @Test
    void initialState_nothingActive() {
        assertThat(config.isAnyActive()).isFalse();
        assertThat(config.shouldFail()).isFalse();
        assertThat(config.isCtRejected()).isFalse();
    }

    // -- Step failure rate --

    @Test
    void stepFailureRate_failsAtConfiguredRate() {
        config.setStepFailureRate(1.0); // 100% — always fails
        assertThat(config.shouldFailByRate()).isTrue();
        assertThat(config.isAnyActive()).isTrue();
    }

    @Test
    void stepFailureRate_neverFailsAtZero() {
        config.setStepFailureRate(0.0);
        for (int i = 0; i < 100; i++) {
            assertThat(config.shouldFailByRate()).isFalse();
        }
    }

    @Test
    void stepFailureRate_clampedTo0And1() {
        config.setStepFailureRate(-0.5);
        assertThat(config.getStepFailureRate()).isEqualTo(0.0);

        config.setStepFailureRate(1.5);
        assertThat(config.getStepFailureRate()).isEqualTo(1.0);
    }

    // -- Fail next N --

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

    // -- Bridge unreachable --

    @Test
    void bridgeUnreachable_activeWithinDuration() {
        config.setBridgeUnreachable(300);
        assertThat(config.isBridgeUnreachable()).isTrue();
        assertThat(config.isAnyActive()).isTrue();
    }

    @Test
    void bridgeUnreachable_inactiveAfterZeroSeconds() {
        config.setBridgeUnreachable(0);
        assertThat(config.isBridgeUnreachable()).isFalse();
    }

    // -- Auth killed --

    @Test
    void authKilled_setsAndDetects() {
        assertThat(config.isAuthKilled()).isFalse();
        config.killAuth();
        assertThat(config.isAuthKilled()).isTrue();
        assertThat(config.isAnyActive()).isTrue();
    }

    @Test
    void authKilled_causesFailure() {
        config.killAuth();
        assertThat(config.shouldFail()).isTrue();
    }

    @Test
    void authKilled_clearedByReset() {
        config.killAuth();
        config.clearAll();
        assertThat(config.isAuthKilled()).isFalse();
    }

    // -- CT rejection --

    @Test
    void ctRejected_toggles() {
        assertThat(config.isCtRejected()).isFalse();
        config.setCTRejected(true);
        assertThat(config.isCtRejected()).isTrue();
        assertThat(config.isAnyActive()).isTrue();
        config.setCTRejected(false);
        assertThat(config.isCtRejected()).isFalse();
    }

    @Test
    void ctRejected_doesNotCauseShouldFail() {
        // CT rejection only affects what payload is sent, not whether the call is skipped
        config.setCTRejected(true);
        assertThat(config.shouldFail()).isFalse();
    }

    // -- shouldFail priority --

    @Test
    void shouldFail_bridgeUnreachableTakesPriority() {
        config.setBridgeUnreachable(300);
        assertThat(config.shouldFail()).isTrue();
    }

    @Test
    void shouldFail_authKilledTakesSecondPriority() {
        config.killAuth();
        assertThat(config.shouldFail()).isTrue();
    }

    @Test
    void shouldFail_failNextTakesThirdPriority() {
        config.setFailNextSteps(1);
        assertThat(config.shouldFail()).isTrue();
        assertThat(config.shouldFail()).isFalse(); // exhausted
    }

    @Test
    void shouldFail_rateLastPriority() {
        config.setStepFailureRate(1.0);
        assertThat(config.shouldFail()).isTrue();
    }

    // -- Clear all --

    @Test
    void clearAll_resetsEverything() {
        config.setStepFailureRate(0.5);
        config.setFailNextSteps(10);
        config.setBridgeUnreachable(300);
        config.killAuth();
        config.setCTRejected(true);

        config.clearAll();

        assertThat(config.getStepFailureRate()).isEqualTo(0.0);
        assertThat(config.getFailNextSteps()).isEqualTo(0);
        assertThat(config.isBridgeUnreachable()).isFalse();
        assertThat(config.isAuthKilled()).isFalse();
        assertThat(config.isCtRejected()).isFalse();
        assertThat(config.isAnyActive()).isFalse();
        assertThat(config.shouldFail()).isFalse();
    }
}
