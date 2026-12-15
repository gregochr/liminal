package org.gregochr.liminal.service;

import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.gregochr.liminal.properties.SchedulingProperties;
import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.model.AlarmType;
import org.gregochr.liminal.model.PlaybackConfig;
import org.gregochr.liminal.repository.AlarmRepository;
import org.gregochr.liminal.repository.PlaybackConfigRepository;
import org.quartz.CronScheduleBuilder;
import org.quartz.JobBuilder;
import org.quartz.JobDetail;
import org.quartz.JobKey;
import org.quartz.Scheduler;
import org.quartz.SchedulerException;
import org.quartz.SimpleScheduleBuilder;
import org.quartz.Trigger;
import org.quartz.TriggerBuilder;
import org.springframework.stereotype.Service;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.StringJoiner;
import java.util.TimeZone;
import java.util.concurrent.ConcurrentHashMap;

/** Schedules alarms with Quartz and tracks the ones ringing now and their snoozes. */
@Service
@Slf4j
public class SchedulerService {

    private static final String ALARM_GROUP = "alarms";
    private static final String SNOOZE_GROUP = "snooze";
    private static final int SNOOZE_MINUTES = 9;

    private final Scheduler scheduler;
    private final SonosPlaybackService sonosPlaybackService;
    private final SpotifyPlaybackService spotifyPlaybackService;
    private final PlaybackConfigRepository configRepository;
    private final AlarmRepository alarmRepository;
    private final SseEmitterService sseEmitterService;
    private final ZoneId alarmZone;

    private final Map<Long, WakeRampState> activeAlarms = new ConcurrentHashMap<>();
    private final Map<Long, JobKey> pendingSnoozes = new ConcurrentHashMap<>();
    private final Map<Long, PendingSnooze> snoozeRestartTimes = new ConcurrentHashMap<>();

    /**
     * A scheduled snooze restart, and who it belongs to.
     *
     * <p>The owner is stored rather than looked up because {@link #getSnoozeInfo} used to find
     * it by walking {@code activeAlarms} — which stopped working the moment snooze began
     * clearing the active ramp, silently breaking the UI's "restarting at hh:mm". The user is
     * a property of the snooze, so it belongs on the snooze.
     *
     * <p>{@code userId} is null only when a snooze is scheduled with no ramp state in this
     * JVM, in which case there is no user to report it to anyway.
     */
    private record PendingSnooze(Long userId, Instant restartTime) {
    }

    /** Creates the service with the Quartz scheduler and the stores and services an alarm firing uses. */
    public SchedulerService(Scheduler scheduler,
                            SonosPlaybackService sonosPlaybackService,
                            SpotifyPlaybackService spotifyPlaybackService,
                            PlaybackConfigRepository configRepository,
                            AlarmRepository alarmRepository,
                            SseEmitterService sseEmitterService,
                            SchedulingProperties schedulingProperties) {
        this.scheduler = scheduler;
        this.sonosPlaybackService = sonosPlaybackService;
        this.spotifyPlaybackService = spotifyPlaybackService;
        this.configRepository = configRepository;
        this.alarmRepository = alarmRepository;
        this.sseEmitterService = sseEmitterService;
        this.alarmZone = schedulingProperties.getTimezone();
        log.info("Alarm times are interpreted in {} (JVM default zone is {}, which is not used)",
                alarmZone, ZoneId.systemDefault());
    }

    // -- Job registration --

    /** Schedules the alarm, replacing any earlier schedule for it. */
    public void scheduleAlarm(Alarm alarm) throws SchedulerException {
        if (!alarm.getEnabled()) {
            unscheduleAlarm(alarm.getId());
            return;
        }

        JobKey jobKey = alarmJobKey(alarm.getId());
        JobDetail jobDetail = JobBuilder.newJob(AlarmJob.class)
                .withIdentity(jobKey)
                .usingJobData(AlarmJob.ALARM_ID_KEY, alarm.getId())
                .storeDurably()
                .build();

        Trigger trigger = buildTrigger(alarm);
        boolean replaced = scheduler.checkExists(jobKey);

        if (replaced) {
            scheduler.deleteJob(jobKey);
        }

        scheduler.scheduleJob(jobDetail, trigger);
        log.info("Alarm scheduled — alarmId={}, type={}, time={}, days={}, volume={}%→{}%, ramp={}min, zone={}, "
                        + "nextFire={}{}",
                alarm.getId(), LogSafe.value(alarm.getAlarmType()), LogSafe.value(alarm.getWakeTime()),
                LogSafe.value(alarm.getDays()), alarm.getStartVolume(), alarm.getTargetVolume(),
                alarm.getRampDurationMinutes(), alarmZone,
                nextFireLocal(trigger), replaced ? " (replaced existing)" : "");
    }

    /** Next firing rendered in the alarm zone, so a wrong-zone trigger is visible in the log. */
    private String nextFireLocal(Trigger trigger) {
        Date next = trigger.getFireTimeAfter(new Date());
        return next == null ? "none" : next.toInstant().atZone(alarmZone).toString();
    }

    /** Removes the alarm's schedule and any pending snooze. */
    public void unscheduleAlarm(Long alarmId) throws SchedulerException {
        JobKey jobKey = alarmJobKey(alarmId);
        if (scheduler.checkExists(jobKey)) {
            scheduler.deleteJob(jobKey);
            log.info("Unscheduled alarm {}", alarmId);
        }
    }

    // -- Snooze --

    /** Snoozes the alarm and returns when it will ring again. */
    public Instant snooze(Long alarmId) throws SchedulerException {
        if (pendingSnoozes.containsKey(alarmId)) {
            log.warn("Snooze rejected — alarmId={}, already pending", alarmId);
            throw new IllegalStateException("Snooze already pending for alarm " + alarmId);
        }

        Instant restartTime = Instant.now().plusSeconds((long) SNOOZE_MINUTES * 60);

        JobKey snoozeKey = snoozeJobKey(alarmId);
        JobDetail job = JobBuilder.newJob(AlarmJob.class)
                .withIdentity(snoozeKey)
                .usingJobData(AlarmJob.ALARM_ID_KEY, alarmId)
                .build();

        Trigger trigger = TriggerBuilder.newTrigger()
                .withIdentity("snooze-trigger-" + alarmId, SNOOZE_GROUP)
                .startAt(Date.from(restartTime))
                // A snooze that was due while the app was down must not fire on restart —
                // waking someone at 11:00 for a snooze they set at 07:09 is worse than not
                // waking them at all. AlarmReconciler also sweeps stale snoozes on boot.
                .withSchedule(oneShotNeverFireLate())
                .build();

        scheduler.scheduleJob(job, trigger);
        pendingSnoozes.put(alarmId, snoozeKey);

        // Captured BEFORE silencing, because silencing removes it.
        WakeRampState state = activeAlarms.get(alarmId);
        snoozeRestartTimes.put(alarmId, new PendingSnooze(
                state != null ? state.userId() : null, restartTime));

        // Actually snooze. Previously this scheduled the restart and did nothing else: the
        // current ramp kept playing and kept climbing, so nine minutes later a second
        // AlarmJob started on the same alarm — playback restarted, volume snapped back to
        // startVolume, and two ramp loops wrote to the same map key and the same speaker.
        // "Snooze" that does not stop the music is not a snooze.
        silenceActiveRamp(alarmId, state);
        if (state != null) {
            log.info("Snooze activated — alarmId={}, userId={}, restartAt={}, observers={}",
                    alarmId, state.userId(), restartTime, sseEmitterService.getEmitterCount(state.userId()));
            sseEmitterService.sendToUser(state.userId(), "wake:snoozed",
                    Map.of("alarmId", alarmId, "restartTime", restartTime.toString()));
        } else {
            log.info("Snooze scheduled — alarmId={}, restartAt={} (no active ramp state)", alarmId, restartTime);
        }

        return restartTime;
    }

    /**
     * Stops the ramp that is currently playing, without touching the pending snooze.
     *
     * <p>Deliberately not {@code clearActive}, which also removes {@code snoozeRestartTimes} —
     * calling it here would wipe the restart time the caller has just recorded and the UI is
     * about to display. Only the active-ramp entry is removed, which is what
     * {@code AlarmJob}'s loop checks to exit.
     */
    private void silenceActiveRamp(Long alarmId, WakeRampState state) {
        activeAlarms.remove(alarmId);

        if (state == null) {
            return;   // nothing playing in this JVM; nothing to pause
        }
        try {
            PlaybackConfig config = configRepository.findByUserId(state.userId()).orElse(null);
            if (config != null) {
                pausePlayback(config);
                log.info("Snooze silenced ramp — alarmId={}, userId={}, wasAtVolume={}%",
                        alarmId, state.userId(), state.currentVolume());
            }
        } catch (Exception e) {
            // Best effort, matching stop(). A failed pause must not stop the snooze being
            // scheduled — the restart is the more important half.
            log.warn("Snooze pause failed — alarmId={}: {}", alarmId, e.getMessage());
        }
    }

    /**
     * Marks a snooze as no longer pending, called by {@link AlarmJob} when it starts.
     *
     * <p>Without this the entry set by {@link #snooze} outlived the job it scheduled, so the
     * second snooze of a morning was rejected with a 409 while the alarm was ringing and the
     * only way out was Stop. {@code cancelSnooze} was the sole remover, and that only runs
     * when the user explicitly cancels.
     */
    public void clearPendingSnooze(Long alarmId) {
        if (pendingSnoozes.remove(alarmId) != null) {
            log.debug("Pending snooze cleared — alarmId={}", alarmId);
        }
    }

    /** Cancels the alarm's pending snooze. */
    public void cancelSnooze(Long alarmId) throws SchedulerException {
        JobKey snoozeKey = pendingSnoozes.remove(alarmId);
        snoozeRestartTimes.remove(alarmId);
        if (snoozeKey != null && scheduler.checkExists(snoozeKey)) {
            scheduler.deleteJob(snoozeKey);
            log.info("Snooze cancelled for alarm {}", alarmId);
        }
    }

    /** Tells whether the alarm has a snooze pending. */
    public boolean hasPendingSnooze(Long alarmId) {
        return pendingSnoozes.containsKey(alarmId);
    }

    // -- Stop --

    /** Stops the alarm if it is ringing. */
    public void stop(Long alarmId) throws SchedulerException {
        WakeRampState state = activeAlarms.get(alarmId);
        // The ramp is cleared once it completes, but playback keeps going — fall back
        // to the alarm's owner so a late Stop still pauses the speakers.
        // Long.valueOf keeps the ternary boxed — a bare state.userId() would make it
        // primitive and NPE when unboxing a null fallback.
        Long userId = state != null ? Long.valueOf(state.userId()) : resolveOwnerId(alarmId);

        if (state != null) {
            log.info("Wake stop requested — alarmId={}, userId={}, wasAtVolume={}%, step={}/{}, observers={}",
                    alarmId, state.userId(), state.currentVolume(), state.step(), state.totalSteps(),
                    sseEmitterService.getEmitterCount(state.userId()));
        } else {
            log.info("Wake stop requested — alarmId={}, userId={} (no active ramp state)", alarmId, userId);
        }

        clearActive(alarmId);
        cancelSnooze(alarmId);

        // Pause playback — best effort
        try {
            PlaybackConfig config = userId != null
                    ? configRepository.findByUserId(userId).orElse(null)
                    : null;
            if (config != null) {
                pausePlayback(config);
                log.info("Wake playback paused — alarmId={}, userId={}, service={}",
                        alarmId, userId, config.getWakeServiceType());
            } else {
                log.warn("Wake stop — no PlaybackConfig resolved for alarmId={}, userId={}, playback not paused",
                        alarmId, userId);
            }
        } catch (Exception e) {
            log.warn("Wake pause failed — alarmId={}, userId={}: {}", alarmId, userId, e.getMessage());
        }

        // Emit stop event
        if (userId != null) {
            sseEmitterService.sendToUser(userId, "wake:stopped",
                    Map.of("alarmId", alarmId, "reason", "user"));
        }
    }

    /** Resolves the owning user of an alarm, or null if the alarm no longer exists. */
    private Long resolveOwnerId(Long alarmId) {
        return alarmRepository.findById(alarmId)
                .map(alarm -> alarm.getUser().getId())
                .orElse(null);
    }

    // -- Active tracking --

    /** Records that the alarm is ringing, with its starting ramp state. */
    public void markActive(Long alarmId, WakeRampState state) {
        activeAlarms.put(alarmId, state);
    }

    /** Replaces the ringing alarm's ramp state with its latest. */
    public void updateWakeState(Long alarmId, WakeRampState state) {
        activeAlarms.put(alarmId, state);
    }

    /** Records that the alarm has stopped ringing. */
    public void clearActive(Long alarmId) {
        activeAlarms.remove(alarmId);
        snoozeRestartTimes.remove(alarmId);
    }

    /** Tells whether the alarm is ringing now. */
    public boolean isActive(Long alarmId) {
        return activeAlarms.containsKey(alarmId);
    }

    /**
     * The active alarm belonging to this user, if any.
     *
     * <p>Replaces a global lookup that returned whichever alarm happened to be first in the
     * map, regardless of owner — so in a household with two accounts one member could see the
     * other's alarm as active, and the UI's Stop button would then act on it.
     */
    public Optional<Long> getActiveAlarmIdForUser(Long userId) {
        return activeAlarms.entrySet().stream()
                .filter(e -> e.getValue().userId() == userId)
                .map(Map.Entry::getKey)
                .findFirst();
    }

    /** Returns the ramp state of the user's ringing alarm, or null if none is ringing. */
    public WakeRampState getWakeState(Long userId) {
        return activeAlarms.values().stream()
                .filter(s -> s.userId() == userId)
                .findFirst()
                .orElse(null);
    }

    /** Returns the user's pending snooze as its alarm id and restart time, or null if there is none. */
    public Map<String, Object> getSnoozeInfo(Long userId) {
        // Reads the snooze records directly. It used to walk activeAlarms to find the user's
        // alarm and then look up its restart time, which only worked while the ramp was still
        // active — and snooze now ends the ramp, which is the whole point of it.
        for (Map.Entry<Long, PendingSnooze> entry : snoozeRestartTimes.entrySet()) {
            PendingSnooze snooze = entry.getValue();
            if (snooze.userId() != null && snooze.userId().equals(userId)) {
                return Map.of("alarmId", entry.getKey(),
                        "restartTime", snooze.restartTime().toString());
            }
        }
        return null;
    }

    /** Clears every ringing alarm when the application shuts down. */
    @PreDestroy
    public void shutdown() {
        for (Map.Entry<Long, WakeRampState> entry : activeAlarms.entrySet()) {
            WakeRampState state = entry.getValue();
            log.info("Shutting down — pausing wake playback for alarm {} (user {})", entry.getKey(), state.userId());
            try {
                PlaybackConfig config = configRepository.findByUserId(state.userId()).orElse(null);
                if (config != null) {
                    pausePlayback(config);
                }
            } catch (Exception e) {
                log.warn("Failed to pause on shutdown for alarm {}: {}", entry.getKey(), e.getMessage());
            }
        }
        activeAlarms.clear();
    }

    // -- Internal --

    Trigger buildTrigger(Alarm alarm) {
        if (alarm.getAlarmType() == AlarmType.ONE_OFF) {
            return buildOneOffTrigger(alarm);
        }
        return buildCronTrigger(alarm);
    }

    private Trigger buildOneOffTrigger(Alarm alarm) {
        LocalTime time = alarm.getWakeTime();

        Instant fireTime = alarm.getDate()
                .atTime(time)
                .atZone(alarmZone)
                .toInstant();

        return TriggerBuilder.newTrigger()
                .withIdentity("trigger-" + alarm.getId(), ALARM_GROUP)
                .startAt(Date.from(fireTime))
                .withSchedule(oneShotNeverFireLate())
                .build();
    }

    private Trigger buildCronTrigger(Alarm alarm) {
        LocalTime time = alarm.getWakeTime();
        String cronDays = toCronDays(alarm.getDays());

        String cronExpression = String.format("0 %d %d ? * %s",
                time.getMinute(), time.getHour(), cronDays);

        return TriggerBuilder.newTrigger()
                .withIdentity("trigger-" + alarm.getId(), ALARM_GROUP)
                .withSchedule(CronScheduleBuilder.cronSchedule(cronExpression)
                        // Never fire a missed alarm late. Quartz's default (SMART_POLICY →
                        // FIRE_ONCE_NOW) would blast a 07:00 alarm the moment the app came
                        // back at 09:00. Harmless while the job store was in memory, because
                        // a restart discarded the trigger entirely; a live hazard now that
                        // triggers persist. Skip the missed firing, keep the schedule.
                        .withMisfireHandlingInstructionDoNothing()
                        // Without this Quartz uses the JVM default zone — UTC in a container —
                        // and a 07:00 alarm fires at 08:00 local through British Summer Time.
                        // The zone is DST-aware, so 07:00 stays 07:00 across both changeovers.
                        .inTimeZone(TimeZone.getTimeZone(alarmZone)))
                .build();
    }

    /**
     * Misfire policy for one-shot triggers (one-off alarms and snoozes).
     *
     * <p>With no repeat count, "reschedule next with existing count" leaves the trigger with
     * no remaining fire times, so a missed firing is dropped rather than executed late. That
     * is the behaviour we want: a one-off alarm for 07:00 on Tuesday, or a snooze due nine
     * minutes ago, must not go off when the app restarts hours later.
     */
    private static SimpleScheduleBuilder oneShotNeverFireLate() {
        return SimpleScheduleBuilder.simpleSchedule()
                .withMisfireHandlingInstructionNextWithExistingCount();
    }

    String toCronDays(List<DayOfWeek> days) {
        if (days == null || days.isEmpty()) {
            return "*";
        }

        Map<DayOfWeek, String> mapping = Map.of(
                DayOfWeek.MONDAY, "MON",
                DayOfWeek.TUESDAY, "TUE",
                DayOfWeek.WEDNESDAY, "WED",
                DayOfWeek.THURSDAY, "THU",
                DayOfWeek.FRIDAY, "FRI",
                DayOfWeek.SATURDAY, "SAT",
                DayOfWeek.SUNDAY, "SUN"
        );

        StringJoiner joiner = new StringJoiner(",");
        for (DayOfWeek day : days) {
            joiner.add(mapping.get(day));
        }
        return joiner.toString();
    }

    private void pausePlayback(PlaybackConfig config) {
        if ("SPOTIFY".equalsIgnoreCase(config.getWakeServiceType())) {
            String deviceId = config.getSpotifyDeviceId();
            spotifyPlaybackService.pause(deviceId != null ? List.of(deviceId) : List.of(), config);
        } else {
            List<String> deviceIds = config.getSonosDeviceIds() != null
                    ? config.getSonosDeviceIds()
                    : List.of();
            sonosPlaybackService.pause(deviceIds, config);
        }
    }

    private JobKey alarmJobKey(Long alarmId) {
        return new JobKey("alarm-" + alarmId, ALARM_GROUP);
    }

    private JobKey snoozeJobKey(Long alarmId) {
        return new JobKey("snooze-" + alarmId, SNOOZE_GROUP);
    }
}
