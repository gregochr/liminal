package org.gregochr.liminal.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class FadeCurveTest {

    // -- LINEAR --

    @Test
    void linear_startAtFull() {
        assertThat(FadeCurve.LINEAR.calculateVolume(40, 0.0)).isEqualTo(40);
    }

    @Test
    void linear_endAtZero() {
        assertThat(FadeCurve.LINEAR.calculateVolume(40, 1.0)).isEqualTo(0);
    }

    @Test
    void linear_halfwayIsHalf() {
        assertThat(FadeCurve.LINEAR.calculateVolume(40, 0.5)).isEqualTo(20);
    }

    @Test
    void linear_progressForVolume() {
        assertThat(FadeCurve.LINEAR.progressForVolume(40, 20))
                .isCloseTo(0.5, org.assertj.core.data.Offset.offset(0.01));
        assertThat(FadeCurve.LINEAR.progressForVolume(40, 0)).isCloseTo(1.0, org.assertj.core.data.Offset.offset(0.01));
    }

    // -- LOGARITHMIC --

    @Test
    void logarithmic_startAtFull() {
        assertThat(FadeCurve.LOGARITHMIC.calculateVolume(40, 0.0)).isEqualTo(40);
    }

    @Test
    void logarithmic_endNearZero() {
        // e^(-4) ≈ 0.018, so 40 * 0.018 ≈ 1
        int vol = FadeCurve.LOGARITHMIC.calculateVolume(40, 1.0);
        assertThat(vol).isLessThanOrEqualTo(1);
    }

    @Test
    void logarithmic_dropsSteeplyAtFirst() {
        // At 25% progress, volume should have dropped significantly
        int vol = FadeCurve.LOGARITHMIC.calculateVolume(40, 0.25);
        assertThat(vol).isLessThan(30); // steeper than linear (which would be 30)
    }

    @Test
    void logarithmic_flatAtEnd() {
        // Difference between 80% and 90% progress should be small
        int vol80 = FadeCurve.LOGARITHMIC.calculateVolume(40, 0.8);
        int vol90 = FadeCurve.LOGARITHMIC.calculateVolume(40, 0.9);
        assertThat(vol80 - vol90).isLessThanOrEqualTo(2);
    }

    @Test
    void logarithmic_progressForVolume_roundTrips() {
        int startVolume = 40;
        for (int target = 1; target < startVolume; target++) {
            double progress = FadeCurve.LOGARITHMIC.progressForVolume(startVolume, target);
            int recovered = FadeCurve.LOGARITHMIC.calculateVolume(startVolume, progress);
            assertThat(recovered).isCloseTo(target, org.assertj.core.data.Offset.offset(1));
        }
    }

    @Test
    void logarithmic_progressForVolumeZero_isOne() {
        assertThat(FadeCurve.LOGARITHMIC.progressForVolume(40, 0)).isEqualTo(1.0);
    }
}
