package org.gregochr.liminal.service;

import lombok.Setter;
import lombok.extern.slf4j.Slf4j;
import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.model.AlarmType;
import org.gregochr.liminal.model.PlaybackConfig;
import org.gregochr.liminal.repository.AlarmRepository;
import org.gregochr.liminal.repository.PlaybackConfigRepository;
import org.quartz.JobExecutionContext;
import org.quartz.JobExecutionException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.quartz.QuartzJobBean;

import java.util.List;
import java.util.Map;

@Slf4j
public class AlarmJob extends QuartzJobBean {

    public static final String ALARM_ID_KEY = "alarmId";

    private static final Map<String, String> CLASSIC_FM_STREAM_URLS = Map.of(
            "classicfm", "http://media-ice.musicradio.com/ClassicFMMP3",
            "classicfm-calm", "http://media-ice.musicradio.com/ClassicFMCalmMP3",
            "classicfm-movies", "http://media-ice.musicradio.com/ClassicFMMoviesMP3"
    );

    @Autowired @Setter
    private AlarmRepository alarmRepository;

    @Autowired @Setter
    private PlaybackConfigRepository configRepository;

    @Autowired @Setter
    private SonosPlaybackService sonosPlaybackService;

    @Autowired @Setter
    private SpotifyPlaybackService spotifyPlaybackService;

    @Autowired @Setter
    private SchedulerService schedulerService;

    @Override
    protected void executeInternal(JobExecutionContext context) throws JobExecutionException {
        long alarmId = context.getMergedJobDataMap().getLong(ALARM_ID_KEY);
        log.info("Alarm job fired for alarm {}", alarmId);

        Alarm alarm = alarmRepository.findById(alarmId).orElse(null);
        if (alarm == null || !alarm.getEnabled()) {
            log.warn("Alarm {} not found or disabled — skipping", alarmId);
            return;
        }

        PlaybackConfig config = configRepository.findByUserId(alarm.getUser().getId()).orElse(null);
        if (config == null) {
            log.error("No PlaybackConfig found for user {} — cannot fire alarm {}", alarm.getUser().getId(), alarmId);
            return;
        }

        // Load persisted Sonos credentials so playback works after container restart
        if (config.getSonosRefreshToken() != null) {
            sonosPlaybackService.setRefreshToken(config.getSonosRefreshToken());
        }
        if (config.getSonosHouseholdId() != null) {
            sonosPlaybackService.setHouseholdId(config.getSonosHouseholdId());
        }

        try {
            schedulerService.markActive(alarmId);
            startPlaybackForAlarm(alarm, config);
            rampVolume(alarm, config);
        } catch (Exception e) {
            log.error("Alarm {} failed: {}", alarmId, e.getMessage(), e);
            // TODO: send push notification via NotificationService
        } finally {
            schedulerService.clearActive(alarmId);
            if (alarm.getAlarmType() == AlarmType.ONE_OFF) {
                alarm.setEnabled(false);
                alarmRepository.save(alarm);
                log.info("One-off alarm {} disabled after firing", alarmId);
            }
        }
    }

    void startPlaybackForAlarm(Alarm alarm, PlaybackConfig config) {
        PlaybackService playbackService = resolvePlaybackService(config.getWakeServiceType());
        PlaybackSource source = resolveSource(config);
        List<String> deviceIds = resolveDeviceIds(config);

        playbackService.startPlayback(source, deviceIds);
        playbackService.setVolume(deviceIds, alarm.getStartVolume());

        log.info("Playback started for alarm {} at volume {}", alarm.getId(), alarm.getStartVolume());
    }

    void rampVolume(Alarm alarm, PlaybackConfig config) {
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
        int volumePerStep = volumeRange / steps;

        int currentVolume = startVol;
        for (int i = 1; i <= steps; i++) {
            try {
                sleep(intervalMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                log.warn("Volume ramp interrupted for alarm {}", alarm.getId());
                return;
            }

            if (!schedulerService.isActive(alarm.getId())) {
                log.info("Alarm {} stopped — aborting volume ramp", alarm.getId());
                return;
            }

            currentVolume = startVol + (volumePerStep * i);
            if (i == steps) {
                currentVolume = targetVol;
            }

            playbackService.setVolume(deviceIds, currentVolume);
            log.debug("Alarm {} volume ramped to {}/{}", alarm.getId(), currentVolume, targetVol);
        }

        log.info("Volume ramp complete for alarm {} — reached {}", alarm.getId(), targetVol);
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
