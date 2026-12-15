package org.gregochr.liminal.service;

import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Pre-calculates the full list of {@link FadeStep}s for a Dusk light fade.
 *
 * <p>Each step represents a 1-unit brightness decrement (in Hue classic 1–254 range),
 * starting from {@code startBrightness} and ending at 1.
 * A final "off" step is appended at the computed end time.
 *
 * <p>Step timestamps are derived by inverting the selected curve, so steps are
 * clustered at the start of the fade (where the perceptual drop is fastest) and
 * spaced further apart near the end.
 *
 * <p>Transition times between steps are set to the interval to the following step,
 * so the hardware smoothly interpolates between states. The final (off) step uses
 * a 3-second transition.
 */
@Component
public class DuskLightFadeStepCalculator {

    /** Transition duration for the final "off" step. */
    private static final long LAST_STEP_TRANSITION_MS = 3_000;

    /** Minimum interval between steps to avoid sending too many rapid commands. */
    private static final long MIN_STEP_INTERVAL_MS = 500;

    private final DuskLightFadeCalculator calculator;

    /** Creates the calculator with the fade calculator it takes its curve from. */
    public DuskLightFadeStepCalculator(DuskLightFadeCalculator calculator) {
        this.calculator = calculator;
    }

    /**
     * Calculates all fade steps.
     *
     * @param startBrightness   starting Hue brightness (1–254)
     * @param fadeDurationMs    total duration of the fade in milliseconds
     * @param curve             brightness curve to apply
     * @param fadeStartTime     absolute time at which the fade begins
     * @return ordered list of steps, the last of which is the "off" step (brightness = 0)
     */
    public List<FadeStep> calculateSteps(int startBrightness, long fadeDurationMs,
                                         DuskLightFadeCalculator.Curve curve, Instant fadeStartTime) {
        if (startBrightness <= 0 || fadeDurationMs <= 0) {
            return List.of();
        }

        List<FadeStep> steps = new ArrayList<>();

        // One step per brightness decrement from (startBrightness - 1) down to 1
        for (int targetBri = startBrightness - 1; targetBri >= 1; targetBri--) {
            double progress = calculator.progressForBrightness(startBrightness, targetBri, curve);
            long offsetMs = Math.round(progress * fadeDurationMs);
            Instant timestamp = fadeStartTime.plusMillis(offsetMs);
            int ct = calculator.colorTempForProgress(progress);
            steps.add(new FadeStep(targetBri, ct, timestamp, 0));
        }

        // Final "off" step fires at the end of the fade duration
        Instant offTimestamp = fadeStartTime.plusMillis(fadeDurationMs);
        steps.add(new FadeStep(0, DuskLightFadeCalculator.CT_END_MIREDS, offTimestamp, LAST_STEP_TRANSITION_MS));

        // Set transition times: each step transitions for as long as the interval to the next step
        for (int i = 0; i < steps.size() - 1; i++) {
            long intervalMs = steps.get(i + 1).getTimestamp().toEpochMilli()
                    - steps.get(i).getTimestamp().toEpochMilli();
            steps.get(i).setTransitionTimeMs(Math.max(intervalMs, MIN_STEP_INTERVAL_MS));
        }

        return steps;
    }
}
