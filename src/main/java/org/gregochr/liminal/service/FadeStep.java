package org.gregochr.liminal.service;

import java.time.Instant;

/**
 * A single step in a Dusk light fade sequence.
 * Brightness is stored in Hue classic range (1–254).
 * Transition time is mutable — computed after all step timestamps are known.
 */
public class FadeStep {

    private final int brightness;       // 1–254 (Hue classic bri)
    private final int colorTempMireds;  // e.g. 222 (cool) → 500 (warm)
    private final Instant timestamp;    // when this step should fire
    private long transitionTimeMs;      // time to reach next step; set after all steps computed

    /** Creates one step of a Hue fade: the brightness and colour temperature to reach, when, and over how long. */
    public FadeStep(int brightness, int colorTempMireds, Instant timestamp, long transitionTimeMs) {
        this.brightness = brightness;
        this.colorTempMireds = colorTempMireds;
        this.timestamp = timestamp;
        this.transitionTimeMs = transitionTimeMs;
    }

    public int getBrightness() {
        return brightness;
    }
    public int getColorTempMireds() {
        return colorTempMireds;
    }
    public Instant getTimestamp() {
        return timestamp;
    }
    public long getTransitionTimeMs() {
        return transitionTimeMs;
    }
    public void setTransitionTimeMs(long transitionTimeMs) {
        this.transitionTimeMs = transitionTimeMs;
    }
}
