package org.gregochr.liminal.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class DuskLightFadeCalculatorTest {

    private final DuskLightFadeCalculator calc = new DuskLightFadeCalculator();

    // -- progressForBrightness ADVANCED --

    @Test
    void progressForBrightness_advanced_zeroAtStart() {
        // At target = start, progress should be 0 (no fade yet)
        double progress = calc.progressForBrightness(100, 100, DuskLightFadeCalculator.Curve.ADVANCED);
        assertThat(progress).isEqualTo(0.0, within(0.001));
    }

    @Test
    void progressForBrightness_advanced_oneAtZeroTarget() {
        // Target brightness of 0 → maximum progress
        double progress = calc.progressForBrightness(100, 0, DuskLightFadeCalculator.Curve.ADVANCED);
        assertThat(progress).isEqualTo(1.0);
    }

    @Test
    void progressForBrightness_advanced_cubicInversion() {
        // progress = 1 - (50/100)^(1/3) = 1 - 0.5^(1/3) ≈ 1 - 0.7937 ≈ 0.2063
        double expected = 1.0 - Math.cbrt(0.5);
        double actual = calc.progressForBrightness(100, 50, DuskLightFadeCalculator.Curve.ADVANCED);
        assertThat(actual).isCloseTo(expected, within(0.001));
    }

    @Test
    void progressForBrightness_advanced_halfBrightnessBefore50PercentFade() {
        // Cubic: 50% brightness is reached before 50% of the fade time
        double progress = calc.progressForBrightness(100, 50, DuskLightFadeCalculator.Curve.ADVANCED);
        assertThat(progress).isLessThan(0.5);
    }

    // -- progressForBrightness SIMPLE --

    @Test
    void progressForBrightness_simple_zeroAtStart() {
        double progress = calc.progressForBrightness(100, 100, DuskLightFadeCalculator.Curve.SIMPLE);
        assertThat(progress).isEqualTo(0.0, within(0.001));
    }

    @Test
    void progressForBrightness_simple_halfAtHalfBrightness() {
        double progress = calc.progressForBrightness(100, 50, DuskLightFadeCalculator.Curve.SIMPLE);
        assertThat(progress).isCloseTo(0.5, within(0.001));
    }

    @Test
    void progressForBrightness_simple_oneAtZeroTarget() {
        double progress = calc.progressForBrightness(100, 0, DuskLightFadeCalculator.Curve.SIMPLE);
        assertThat(progress).isEqualTo(1.0);
    }

    // -- progressForBrightness edge cases --

    @Test
    void progressForBrightness_zeroStart_returnsOne() {
        double progress = calc.progressForBrightness(0, 50, DuskLightFadeCalculator.Curve.ADVANCED);
        assertThat(progress).isEqualTo(1.0);
    }

    // -- colorTempForProgress --

    @Test
    void colorTempForProgress_zeroProgress_returnsCoolTemp() {
        assertThat(calc.colorTempForProgress(0.0))
                .isEqualTo(DuskLightFadeCalculator.CT_START_MIREDS);
    }

    @Test
    void colorTempForProgress_fullProgress_returnsWarmTemp() {
        assertThat(calc.colorTempForProgress(1.0))
                .isEqualTo(DuskLightFadeCalculator.CT_END_MIREDS);
    }

    @Test
    void colorTempForProgress_halfProgress_isMidpoint() {
        int expected = (DuskLightFadeCalculator.CT_START_MIREDS + DuskLightFadeCalculator.CT_END_MIREDS) / 2;
        assertThat(calc.colorTempForProgress(0.5)).isCloseTo(expected, within(2));
    }

    @Test
    void colorTempForProgress_clampsBelowZero() {
        assertThat(calc.colorTempForProgress(-0.5))
                .isEqualTo(DuskLightFadeCalculator.CT_START_MIREDS);
    }

    @Test
    void colorTempForProgress_clampsAboveOne() {
        assertThat(calc.colorTempForProgress(1.5))
                .isEqualTo(DuskLightFadeCalculator.CT_END_MIREDS);
    }

    @Test
    void colorTempForProgress_increasesMonotonically() {
        double prev = DuskLightFadeCalculator.CT_START_MIREDS;
        for (double p = 0.1; p <= 1.0; p += 0.1) {
            double ct = calc.colorTempForProgress(p);
            assertThat(ct).isGreaterThanOrEqualTo(prev);
            prev = ct;
        }
    }
}
