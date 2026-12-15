package org.gregochr.liminal.service;

import org.springframework.stereotype.Component;

/**
 * Stateless calculator for Dusk light fade curves.
 *
 * <p>Two curves are supported:
 * <ul>
 *   <li><b>ADVANCED</b> — cubic inversion based on Stevens' Power Law. The perceived brightness
 *       falls steeply at first then slows, matching how the human eye adapts to darkness.</li>
 *   <li><b>SIMPLE</b> — uniform (linear) distribution. Equal time between each brightness step.</li>
 * </ul>
 *
 * <p>Colour temperature shifts linearly from 222 mireds (≈4500 K, neutral daylight) at fade
 * start to 500 mireds (≈2000 K, warm candlelight) at fade end, independent of the brightness
 * curve.
 */
@Component
public class DuskLightFadeCalculator {

    /** Colour temperature at fade start (neutral daylight). */
    static final int CT_START_MIREDS = 222;

    /** Colour temperature at fade end (warm candlelight). */
    static final int CT_END_MIREDS = 500;

    /** The curve a dusk light fade follows: the advanced one or the simple one. */
    public enum Curve { ADVANCED, SIMPLE }

    /**
     * Returns the fade progress (0.0 → 1.0) at which the brightness reaches {@code targetBri},
     * starting from {@code startBri}.
     *
     * <p>ADVANCED: {@code progress = 1 − (targetBri / startBri) ^ (1/3)} (cube-root inversion)
     * <br>SIMPLE:   {@code progress = 1 − targetBri / startBri} (linear)
     */
    public double progressForBrightness(int startBri, int targetBri, Curve curve) {
        if (startBri <= 0) {
            return 1.0;
        }
        if (targetBri <= 0) {
            return 1.0;
        }
        double fraction = (double) targetBri / startBri;
        return switch (curve) {
            case ADVANCED -> 1.0 - Math.cbrt(fraction);
            case SIMPLE   -> 1.0 - fraction;
        };
    }

    /**
     * Returns the colour temperature in mireds at a given fade progress.
     * Interpolates linearly from {@link #CT_START_MIREDS} to {@link #CT_END_MIREDS}.
     */
    public int colorTempForProgress(double progress) {
        double clamped = Math.max(0.0, Math.min(1.0, progress));
        return (int) Math.round(CT_START_MIREDS + clamped * (CT_END_MIREDS - CT_START_MIREDS));
    }
}
