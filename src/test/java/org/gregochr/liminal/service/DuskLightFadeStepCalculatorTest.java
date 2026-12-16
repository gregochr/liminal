package org.gregochr.liminal.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class DuskLightFadeStepCalculatorTest {

    private DuskLightFadeStepCalculator calculator;

    @BeforeEach
    void setUp() {
        calculator = new DuskLightFadeStepCalculator(new DuskLightFadeCalculator());
    }

    // -- step count --

    @Test
    void calculateSteps_returnsCorrectStepCount() {
        // startBrightness=10: 9 dimming steps (10→9, …, 10→1) + 1 off step = 10 total
        List<FadeStep> steps = calculateSteps(10);
        assertThat(steps).hasSize(10);
    }

    @Test
    void calculateSteps_lastStepHasZeroBrightness() {
        List<FadeStep> steps = calculateSteps(10);
        assertThat(steps.get(steps.size() - 1).getBrightness()).isEqualTo(0);
    }

    @Test
    void calculateSteps_brightnessDescendsFromStartMinusOne() {
        List<FadeStep> steps = calculateSteps(10);
        // First step should be startBrightness - 1 = 9
        assertThat(steps.get(0).getBrightness()).isEqualTo(9);
    }

    @Test
    void calculateSteps_brightnessIsStrictlyDecreasing() {
        List<FadeStep> steps = calculateSteps(50);
        for (int i = 0; i < steps.size() - 1; i++) {
            assertThat(steps.get(i).getBrightness()).isGreaterThan(steps.get(i + 1).getBrightness());
        }
    }

    // -- timestamps --

    @Test
    void calculateSteps_firstTimestampIsAfterFadeStart() {
        Instant start = Instant.now();
        List<FadeStep> steps = calculateSteps(50, start);
        assertThat(steps.get(0).getTimestamp()).isAfterOrEqualTo(start);
    }

    @Test
    void calculateSteps_lastTimestampIsAtFadeEnd() {
        Instant start = Instant.EPOCH;
        long durationMs = 60_000;
        List<FadeStep> steps = calculator.calculateSteps(50, durationMs,
                DuskLightFadeCalculator.Curve.ADVANCED, start);
        assertThat(steps.get(steps.size() - 1).getTimestamp()).isEqualTo(start.plusMillis(durationMs));
    }

    @Test
    void calculateSteps_timestampsAreMonotonicallyIncreasing() {
        List<FadeStep> steps = calculateSteps(30);
        for (int i = 0; i < steps.size() - 1; i++) {
            assertThat(steps.get(i).getTimestamp())
                    .isBeforeOrEqualTo(steps.get(i + 1).getTimestamp());
        }
    }

    @Test
    void calculateSteps_advancedCurveClustersStepsAtStart() {
        Instant start = Instant.EPOCH;
        long durationMs = 10_000;
        List<FadeStep> advancedSteps = calculator.calculateSteps(10, durationMs,
                DuskLightFadeCalculator.Curve.ADVANCED, start);
        List<FadeStep> simpleSteps = calculator.calculateSteps(10, durationMs,
                DuskLightFadeCalculator.Curve.SIMPLE, start);

        // Advanced: first dimming step fires earlier than Simple (clustered at start)
        assertThat(advancedSteps.get(0).getTimestamp())
                .isBefore(simpleSteps.get(0).getTimestamp());
    }

    // -- transition times --

    @Test
    void calculateSteps_transitionTimesArePositive() {
        List<FadeStep> steps = calculateSteps(20);
        for (FadeStep step : steps) {
            assertThat(step.getTransitionTimeMs()).isPositive();
        }
    }

    @Test
    void calculateSteps_transitionTimeEqualsIntervalToNextStep() {
        Instant start = Instant.EPOCH;
        long durationMs = 60_000;
        List<FadeStep> steps = calculator.calculateSteps(10, durationMs,
                DuskLightFadeCalculator.Curve.SIMPLE, start);

        for (int i = 0; i < steps.size() - 2; i++) {
            long interval = steps.get(i + 1).getTimestamp().toEpochMilli()
                    - steps.get(i).getTimestamp().toEpochMilli();
            long expectedTransition = Math.max(interval, 500L);
            assertThat(steps.get(i).getTransitionTimeMs()).isEqualTo(expectedTransition);
        }
    }

    // -- colour temperature --

    @Test
    void calculateSteps_colorTempProgressesFromCoolToWarm() {
        List<FadeStep> steps = calculateSteps(50);
        int firstCt = steps.get(0).getColorTempMireds();
        int lastCt = steps.get(steps.size() - 1).getColorTempMireds();
        assertThat(firstCt).isLessThan(lastCt);
        assertThat(firstCt).isGreaterThanOrEqualTo(DuskLightFadeCalculator.CT_START_MIREDS);
        assertThat(lastCt).isLessThanOrEqualTo(DuskLightFadeCalculator.CT_END_MIREDS);
    }

    // -- edge cases --

    @Test
    void calculateSteps_zeroStartBrightness_returnsEmpty() {
        List<FadeStep> steps = calculateSteps(0);
        assertThat(steps).isEmpty();
    }

    @Test
    void calculateSteps_zeroDuration_returnsEmpty() {
        List<FadeStep> steps = calculator.calculateSteps(50, 0,
                DuskLightFadeCalculator.Curve.ADVANCED, Instant.now());
        assertThat(steps).isEmpty();
    }

    @Test
    void calculateSteps_startBrightnessOne_returnsOneOffStep() {
        // startBrightness=1 → no dimming steps, just the "off" step
        List<FadeStep> steps = calculateSteps(1);
        assertThat(steps).hasSize(1);
        assertThat(steps.get(0).getBrightness()).isEqualTo(0);
    }

    // -- helpers --

    private List<FadeStep> calculateSteps(int startBrightness) {
        return calculateSteps(startBrightness, Instant.now());
    }

    private List<FadeStep> calculateSteps(int startBrightness, Instant start) {
        return calculator.calculateSteps(startBrightness, 60_000,
                DuskLightFadeCalculator.Curve.ADVANCED, start);
    }
}
