package org.gregochr.liminal.service;

import lombok.extern.slf4j.Slf4j;
import org.gregochr.liminal.model.PlaybackConfig;
import org.quartz.JobBuilder;
import org.quartz.JobDataMap;
import org.quartz.JobDetail;
import org.quartz.JobKey;
import org.quartz.Scheduler;
import org.quartz.SchedulerException;
import org.quartz.SimpleTrigger;
import org.quartz.Trigger;
import org.quartz.TriggerBuilder;
import org.quartz.impl.matchers.GroupMatcher;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Date;
import java.util.List;

/**
 * Drives the Dusk light fade by scheduling each {@link FadeStep} as an individual
 * Quartz {@link SimpleTrigger} one-shot job.
 *
 * <p>All jobs for a given user are placed in group {@code "hue-<userId>"}, making
 * bulk cancellation (on sleep stop) a single Quartz group-delete call.
 *
 * <p>Hue calls are completely independent of the music ramp — failures are logged
 * and never propagate to the caller.
 */
@Service
@Slf4j
public class DuskLightFadeScheduler {

    /** Light fade extends this many minutes beyond the music ramp duration. */
    static final int EXTRA_FADE_MINUTES = 10;

    private static final String GROUP_PREFIX = "hue-";

    /** Transition for the final "off" step in deciseconds (= 3 s). */
    private static final int OFF_TRANSITION_DS = 30;

    private final Scheduler scheduler;
    private final DuskLightFadeStepCalculator stepCalculator;

    /** Creates the scheduler with the Quartz scheduler and the step calculator. */
    public DuskLightFadeScheduler(Scheduler scheduler, DuskLightFadeStepCalculator stepCalculator) {
        this.scheduler = scheduler;
        this.stepCalculator = stepCalculator;
    }

    /**
     * Pre-calculates all fade steps and schedules them as Quartz one-shot jobs.
     *
     * <p>The light fade always uses the ADVANCED (cubic) curve and runs for
     * {@code musicDurationMinutes + EXTRA_FADE_MINUTES}.
     *
     * @param userId               user whose Hue lights to fade
     * @param config               PlaybackConfig containing Hue credentials and room IDs
     * @param startBrightness      starting Hue brightness 1–254 (typically read from speaker start volume)
     * @param musicDurationMinutes duration of the music ramp in minutes
     */
    public void startFade(Long userId, PlaybackConfig config, int startBrightness, int musicDurationMinutes) {
        if (!shouldFade(config)) {
            return;
        }

        int fadeDurationMinutes = musicDurationMinutes + EXTRA_FADE_MINUTES;
        long fadeDurationMs = (long) fadeDurationMinutes * 60_000;
        Instant fadeStart = Instant.now();

        List<FadeStep> steps = stepCalculator.calculateSteps(
                startBrightness, fadeDurationMs, DuskLightFadeCalculator.Curve.ADVANCED, fadeStart);

        if (steps.isEmpty()) {
            log.warn("Dusk fade — no steps calculated (startBrightness={}), skipping — user={}",
                    startBrightness, userId);
            return;
        }

        String group = groupName(userId);
        String groupedLightIdsCsv = String.join(",", config.getHueRoomIds());

        int scheduled = 0;
        for (int i = 0; i < steps.size(); i++) {
            FadeStep step = steps.get(i);
            try {
                long transitionMs = step.getTransitionTimeMs();
                int transitionDs = (int) Math.max(1, transitionMs / 100);

                // The bridge IP and app key are deliberately NOT stored here. Job data is
                // about to become persistent (Quartz JDBC job store), and Quartz serialises
                // the JobDataMap into QRTZ_JOB_DETAILS.JOB_DATA — which would write the Hue
                // credential to the database in plaintext. The job resolves both from the
                // user's PlaybackConfig at execution time instead.
                JobDataMap data = new JobDataMap();
                data.put(HueFadeStepJob.KEY_USER_ID,           userId);
                data.put(HueFadeStepJob.KEY_GROUPED_LIGHT_IDS, groupedLightIdsCsv);
                data.put(HueFadeStepJob.KEY_BRIGHTNESS,        step.getBrightness());
                data.put(HueFadeStepJob.KEY_COLOR_TEMP_MIREDS, step.getColorTempMireds());
                data.put(HueFadeStepJob.KEY_TRANSITION_DS,     transitionDs);

                JobDetail job = JobBuilder.newJob(HueFadeStepJob.class)
                        .withIdentity("hue-step-" + userId + "-" + i, group)
                        .usingJobData(data)
                        .build();

                Trigger trigger = TriggerBuilder.newTrigger()
                        .withIdentity("hue-trigger-" + userId + "-" + i, group)
                        .startAt(Date.from(step.getTimestamp()))
                        .build();

                scheduler.scheduleJob(job, trigger);
                scheduled++;
            } catch (SchedulerException e) {
                log.warn("Dusk fade — failed to schedule step {} — user={}: {}", i, userId, e.getMessage());
            }
        }

        log.info("Dusk fade scheduled — user={}, steps={}, startBri={}, fadeDuration={}min (music {}min + extra {}min)",
                userId, scheduled, startBrightness, fadeDurationMinutes, musicDurationMinutes, EXTRA_FADE_MINUTES);
    }

    /**
     * Cancels all pending Hue fade steps for a user by deleting the Quartz job group.
     */
    public void cancelFade(Long userId) {
        String group = groupName(userId);
        try {
            java.util.Set<JobKey> keys = scheduler.getJobKeys(GroupMatcher.groupEquals(group));
            if (!keys.isEmpty()) {
                scheduler.deleteJobs(keys.stream().toList());
                log.info("Dusk fade cancelled — user={}, jobs deleted={}", userId, keys.size());
            }
        } catch (SchedulerException e) {
            log.warn("Dusk fade cancel failed — user={}: {}", userId, e.getMessage());
        }
    }

    private boolean shouldFade(PlaybackConfig config) {
        return config.isHueEnabled()
                && config.getHueRoomIds() != null
                && !config.getHueRoomIds().isEmpty()
                && config.getHueBridgeIp() != null
                && config.getHueAppKey() != null;
    }

    private String groupName(Long userId) {
        return GROUP_PREFIX + userId;
    }
}
