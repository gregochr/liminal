package org.gregochr.liminal.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.model.AlarmType;
import org.gregochr.liminal.model.PlaybackConfig;
import org.gregochr.liminal.repository.AlarmRepository;
import org.gregochr.liminal.repository.PlaybackConfigRepository;
import org.quartz.JobExecutionContext;
import org.quartz.JobExecutionException;
import org.springframework.scheduling.quartz.QuartzJobBean;

import java.util.List;
import java.util.Map;

/**
 * Fires one alarm: starts playback, ramps the volume and tells the user if it fails.
 *
 * <p>Collaborators arrive through the constructor. Quartz creates a job instance for every
 * firing, and Spring Boot's Quartz auto-configuration builds each one through the application
 * context's bean factory, which resolves the constructor arguments; {@code AlarmJobFiringIT}
 * proves a real scheduled firing gets every one of them.
 */
@Slf4j
@RequiredArgsConstructor
public class AlarmJob extends QuartzJobBean {

    public static final String ALARM_ID_KEY = "alarmId";

    private static final Map<String, String> CLASSIC_FM_STREAM_URLS = Map.of(
            "classicfm", "http://media-ice.musicradio.com/ClassicFMMP3",
            "classicfm-calm", "http://media-ice.musicradio.com/ClassicFMCalmMP3",
            "classicfm-movies", "http://media-ice.musicradio.com/ClassicFMMoviesMP3"
    );

    private final AlarmRepository alarmRepository;
    private final PlaybackConfigRepository configRepository;
    private final SonosPlaybackService sonosPlaybackService;
    private final SpotifyPlaybackService spotifyPlaybackService;
    private final SchedulerService schedulerService;
    private final SseEmitterService sseEmitterService;
    private final HueService hueService;
    private final NotificationService notificationService;

    @Override
    protected void executeInternal(JobExecutionContext context) throws JobExecutionException {
        long alarmId = context.getMergedJobDataMap().getLong(ALARM_ID_KEY);
        log.info("Alarm fired — alarmId={}", alarmId);

        // Whatever scheduled this run — the original trigger or a snooze — any snooze for
        // this alarm has now come due, so it is no longer pending. Without this the entry
        // outlived the job it scheduled and the next snooze was rejected with a 409 while
        // the alarm was ringing, leaving Stop as the only way out.
        schedulerService.clearPendingSnooze(alarmId);

        Alarm alarm = alarmRepository.findById(alarmId).orElse(null);
        if (alarm == null || !alarm.getEnabled()) {
            log.warn("Alarm {} not found or disabled — skipping", alarmId);
            return;
        }

        Long userId = alarm.getUser().getId();
        PlaybackConfig config = configRepository.findByUserId(userId).orElse(null);
        if (config == null) {
            log.error("No PlaybackConfig for user {} — cannot fire alarm {}", userId, alarmId);
            return;
        }

        try {
            int startVol = alarm.getStartVolume();
            int targetVol = alarm.getTargetVolume();
            int rampMinutes = alarm.getRampDurationMinutes();
            int volumeRange = targetVol - startVol;
            int steps = (rampMinutes > 0 && startVol < targetVol)
                    ? Math.min(volumeRange, rampMinutes) : 0;
            List<String> deviceIds = resolveDeviceIds(config);
            PlaybackSource source = resolveSource(config);

            log.info("Wake initiated — alarmId={}, userId={}, type={}, service={}, source={}, devices=[{}], " +
                            "startVol={}%, targetVol={}%, rampMinutes={}, steps={}, observers={}",
                    alarmId, userId, alarm.getAlarmType(), config.getWakeServiceType(),
                    describeSource(source), String.join(", ", deviceIds),
                    startVol, targetVol, rampMinutes, steps, sseEmitterService.getEmitterCount(userId));

            WakeRampState initialState = new WakeRampState(alarmId, userId, startVol, targetVol, 0, steps, rampMinutes);
            schedulerService.markActive(alarmId, initialState);

            sseEmitterService.sendToUser(userId, "wake:started",
                    Map.of("alarmId", alarmId, "startVolume", startVol, "targetVolume", targetVol,
                            "rampMinutes", rampMinutes));

            startPlaybackForAlarm(alarm, config);
            rampVolume(alarm, config, userId);

            log.info("Wake complete — alarmId={}, userId={}, reachedVolume={}%, observers={}",
                    alarmId, userId, targetVol, sseEmitterService.getEmitterCount(userId));
            sseEmitterService.sendToUser(userId, "wake:stopped",
                    Map.of("alarmId", alarmId, "reason", "complete"));
        // Throwable, not Exception, deliberately. A linkage Error is exactly the kind of
        // failure that must still reach the user, and it is not an Exception: when the
        // vendored sonos-java-client met Spring Framework 7, every Sonos call threw
        // IncompatibleClassChangeError, this handler did not run, and the alarm failed with
        // no push notification and no wake:failed event — while the finally block below
        // still disabled the one-off alarm, so it was recorded as having fired. An alarm
        // that does not play is survivable; one that does not play and tells nobody is the
        // failure this app exists to prevent, so the net is cast as wide as the JVM allows.
        } catch (Throwable t) {
            log.error("Wake failed — alarmId={}, userId={}: {}", alarmId, userId, t.getMessage(), t);
            notifyWakeFailure(userId, alarmId, t);
            sseEmitterService.sendToUser(userId, "wake:failed",
                    Map.of("alarmId", alarmId, "reason", describeFailure(t)));
        } finally {
            schedulerService.clearActive(alarmId);
            if (alarm.getAlarmType() == AlarmType.ONE_OFF) {
                alarm.setEnabled(false);
                alarmRepository.save(alarm);
                log.info("One-off alarm {} disabled after firing", alarmId);
            }
        }
    }

    /**
     * Volume at step {@code i} of a ramp, interpolated across the whole range.
     *
     * <p>Replaces {@code startVol + (volumeRange / steps) * i}, which floored the per-step
     * increment and dumped the entire remainder on the final step. A 10%→60% ramp over 30
     * minutes has a range of 50 and 30 steps, so the increment floored to 1: the ramp crept
     * to 39% by minute 29 and then jumped 21 points to 60% in a single command. For a
     * gradual wake-up that is the opposite of the intended behaviour — 29 minutes of barely
     * moving, then a jolt.
     *
     * <p>Interpolating instead spreads the remainder: consecutive steps differ by at most one
     * percentage point more than the average, and the final step lands exactly on
     * {@code targetVol} by construction rather than being forced there. Rounding is
     * half-up via {@code + steps / 2}, so the curve stays centred rather than trailing low.
     */
    static int volumeAtStep(int startVol, int volumeRange, int steps, int i) {
        return startVol + (volumeRange * i + steps / 2) / steps;
    }

    /**
     * Sends the wake-failure push notification.
     *
     * <p>This is the app's entire safety net for a failed alarm: nobody is watching a log at
     * 07:00, and the UI shows nothing useful if the wake never started. It was a {@code TODO}
     * from the initial release until 2026-08-27.
     *
     * <p>Wrapped in its own try/catch on purpose. A push that fails — VAPID keys unset, APNs
     * unreachable, a malformed subscription — must not replace the wake failure with a
     * notification failure in the logs. The original error is already logged by the caller;
     * this only adds a line saying the alert could not be delivered, which is itself
     * diagnostic: it means the user was told nothing at all.
     */
    private void notifyWakeFailure(Long userId, Long alarmId, Throwable cause) {
        try {
            notificationService.notifyAlarmFailure(userId, alarmId, describeFailure(cause));
        } catch (Throwable e) {
            log.error("Wake failure NOT notified — alarmId={}, userId={}: push failed: {}",
                    alarmId, userId, e.getMessage(), e);
        }
    }

    private static String describeFailure(Throwable t) {
        String msg = t.getMessage();
        return (msg == null || msg.isBlank()) ? t.getClass().getSimpleName() : msg;
    }

    void startPlaybackForAlarm(Alarm alarm, PlaybackConfig config) {
        PlaybackService playbackService = resolvePlaybackService(config.getWakeServiceType());
        PlaybackSource source = resolveSource(config);
        List<String> deviceIds = resolveDeviceIds(config);

        playbackService.startPlayback(source, deviceIds, config);
        log.info("Wake playback started — alarmId={}, service={}, source={}, devices=[{}]",
                alarm.getId(), config.getWakeServiceType(), describeSource(source),
                String.join(", ", deviceIds));

        playbackService.setVolume(deviceIds, alarm.getStartVolume(), config);
        log.info("Wake initial volume set — alarmId={}, volume={}%, devices=[{}]",
                alarm.getId(), alarm.getStartVolume(), String.join(", ", deviceIds));

        if (config.isHueEnabled() && config.getHueRoomIds() != null && !config.getHueRoomIds().isEmpty()) {
            // Two separate guards, not one. HueService throws on a failed command (so its circuit
            // breaker can see it), which means a failed setOn must not skip the brightness
            // command that follows — that is how it behaved when failure was a silent return.
            try {
                hueService.setOn(config.getHueRoomIds(), true, config);
            } catch (Exception e) {
                log.warn("Hue setOn failed at wake start — alarmId={}: {}", alarm.getId(), e.getMessage());
            }
            try {
                hueService.setBrightness(config.getHueRoomIds(), alarm.getStartVolume(), config);
                log.info("Wake Hue lights on — alarmId={}, brightness={}%", alarm.getId(), alarm.getStartVolume());
            } catch (Exception e) {
                log.warn("Hue setBrightness failed at wake start — alarmId={}: {}", alarm.getId(), e.getMessage());
            }
        }
    }

    void rampVolume(Alarm alarm, PlaybackConfig config, Long userId) {
        PlaybackService playbackService = resolvePlaybackService(config.getWakeServiceType());
        List<String> deviceIds = resolveDeviceIds(config);

        int startVol = alarm.getStartVolume();
        int targetVol = alarm.getTargetVolume();
        int rampMinutes = alarm.getRampDurationMinutes();

        if (rampMinutes <= 0 || startVol >= targetVol) {
            return;
        }

        int volumeRange = targetVol - startVol;
        int steps = Math.min(volumeRange, rampMinutes);
        long intervalMs = (long) rampMinutes * 60_000 / steps;

        log.info("Wake ramp starting — alarmId={}, {}%→{}%, steps={}, intervalMs={}",
                alarm.getId(), startVol, targetVol, steps, intervalMs);

        int currentVolume = startVol;
        for (int i = 1; i <= steps; i++) {
            try {
                sleep(intervalMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                log.warn("Wake ramp interrupted — alarmId={}, wasAtStep={}/{}", alarm.getId(), i, steps);
                return;
            }

            if (!schedulerService.isActive(alarm.getId())) {
                log.info("Wake ramp aborted (alarm stopped) — alarmId={}, step={}/{}", alarm.getId(), i, steps);
                return;
            }

            currentVolume = volumeAtStep(startVol, volumeRange, steps, i);

            playbackService.setVolume(deviceIds, currentVolume, config);
            log.info("Wake ramp — alarmId={}, volume={}%, step={}/{}", alarm.getId(), currentVolume, i, steps);

            if (config.isHueEnabled() && config.getHueRoomIds() != null && !config.getHueRoomIds().isEmpty()) {
                try {
                    hueService.setBrightness(config.getHueRoomIds(), currentVolume, config);
                } catch (Exception e) {
                    log.warn("Hue setBrightness failed — alarmId={}, step={}: {}", alarm.getId(), i, e.getMessage());
                }
            }

            // Update tracked state and emit progress
            WakeRampState state = new WakeRampState(alarm.getId(), userId, currentVolume, targetVol, i, steps,
                    rampMinutes);
            schedulerService.updateWakeState(alarm.getId(), state);
            sseEmitterService.sendToUser(userId, "wake:progress",
                    Map.of("alarmId", alarm.getId(), "volume", currentVolume, "step", i, "totalSteps", steps));
        }

        log.info("Wake ramp complete — alarmId={}, finalVolume={}%", alarm.getId(), targetVol);
    }

    private String describeSource(PlaybackSource source) {
        if (source instanceof PlaybackSource.Stream s) {
            return s.url();
        }
        if (source instanceof PlaybackSource.Playlist p) {
            return "playlist:" + p.id();
        }
        return source.toString();
    }

    void sleep(long millis) throws InterruptedException {
        Thread.sleep(millis);
    }

    PlaybackService resolvePlaybackService(String serviceType) {
        if ("SPOTIFY".equalsIgnoreCase(serviceType)) {
            return spotifyPlaybackService;
        }
        return sonosPlaybackService;
    }

    PlaybackSource resolveSource(PlaybackConfig config) {
        if ("SPOTIFY".equalsIgnoreCase(config.getWakeServiceType())) {
            return new PlaybackSource.Playlist(config.getWakePlaylistId());
        }
        String streamId = config.getWakeStreamId();
        String url = CLASSIC_FM_STREAM_URLS.getOrDefault(streamId, streamId);
        return new PlaybackSource.Stream(url);
    }

    List<String> resolveDeviceIds(PlaybackConfig config) {
        if ("SPOTIFY".equalsIgnoreCase(config.getWakeServiceType())) {
            return config.getSpotifyDeviceId() != null
                    ? List.of(config.getSpotifyDeviceId())
                    : List.of();
        }
        return config.getSonosDeviceIds() != null
                ? config.getSonosDeviceIds()
                : List.of();
    }
}
