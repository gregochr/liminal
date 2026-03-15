package org.gregochr.liminal.service;

import lombok.extern.slf4j.Slf4j;
import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.model.AlarmType;
import org.gregochr.liminal.model.PlaybackConfig;
import org.gregochr.liminal.repository.PlaybackConfigRepository;
import org.quartz.*;
import org.springframework.stereotype.Service;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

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

    private final Set<Long> activeAlarms = ConcurrentHashMap.newKeySet();
    private final Map<Long, JobKey> pendingSnoozes = new ConcurrentHashMap<>();

    public SchedulerService(Scheduler scheduler,
                            SonosPlaybackService sonosPlaybackService,
                            SpotifyPlaybackService spotifyPlaybackService,
                            PlaybackConfigRepository configRepository) {
        this.scheduler = scheduler;
        this.sonosPlaybackService = sonosPlaybackService;
        this.spotifyPlaybackService = spotifyPlaybackService;
        this.configRepository = configRepository;
    }

    // -- Job registration --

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

        if (scheduler.checkExists(jobKey)) {
            scheduler.deleteJob(jobKey);
        }

        scheduler.scheduleJob(jobDetail, trigger);
        log.info("Scheduled alarm {} at {}", alarm.getId(), alarm.getWakeTime());
    }

    public void unscheduleAlarm(Long alarmId) throws SchedulerException {
        JobKey jobKey = alarmJobKey(alarmId);
        if (scheduler.checkExists(jobKey)) {
            scheduler.deleteJob(jobKey);
            log.info("Unscheduled alarm {}", alarmId);
        }
    }

    // -- Snooze --

    public Instant snooze(Long alarmId) throws SchedulerException {
        if (pendingSnoozes.containsKey(alarmId)) {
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
                .build();

        scheduler.scheduleJob(job, trigger);
        pendingSnoozes.put(alarmId, snoozeKey);

        log.info("Snooze scheduled for alarm {} — restart at {}", alarmId, restartTime);
        return restartTime;
    }

    public void cancelSnooze(Long alarmId) throws SchedulerException {
        JobKey snoozeKey = pendingSnoozes.remove(alarmId);
        if (snoozeKey != null && scheduler.checkExists(snoozeKey)) {
            scheduler.deleteJob(snoozeKey);
            log.info("Snooze cancelled for alarm {}", alarmId);
        }
    }

    public boolean hasPendingSnooze(Long alarmId) {
        return pendingSnoozes.containsKey(alarmId);
    }

    // -- Stop --

    public void stop(Long alarmId) throws SchedulerException {
        clearActive(alarmId);
        cancelSnooze(alarmId);

        // Pause playback on all services — best effort
        try {
            PlaybackConfig config = configRepository.findByUserId(alarmId).orElse(null);
            if (config != null) {
                pausePlayback(config);
            }
        } catch (Exception e) {
            log.warn("Failed to pause playback on stop for alarm {}: {}", alarmId, e.getMessage());
        }

        log.info("Alarm {} stopped", alarmId);
    }

    // -- Active tracking --

    public void markActive(Long alarmId) {
        activeAlarms.add(alarmId);
    }

    public void clearActive(Long alarmId) {
        activeAlarms.remove(alarmId);
    }

    public boolean isActive(Long alarmId) {
        return activeAlarms.contains(alarmId);
    }

    public Optional<Long> getActiveAlarmId() {
        return activeAlarms.stream().findFirst();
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
                .atZone(ZoneId.systemDefault())
                .toInstant();

        return TriggerBuilder.newTrigger()
                .withIdentity("trigger-" + alarm.getId(), ALARM_GROUP)
                .startAt(Date.from(fireTime))
                .build();
    }

    private Trigger buildCronTrigger(Alarm alarm) {
        LocalTime time = alarm.getWakeTime();
        String cronDays = toCronDays(alarm.getDays());

        String cronExpression = String.format("0 %d %d ? * %s",
                time.getMinute(), time.getHour(), cronDays);

        return TriggerBuilder.newTrigger()
                .withIdentity("trigger-" + alarm.getId(), ALARM_GROUP)
                .withSchedule(CronScheduleBuilder.cronSchedule(cronExpression))
                .build();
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
            spotifyPlaybackService.pause(deviceId != null ? List.of(deviceId) : List.of());
        } else {
            List<String> deviceIds = config.getSonosDeviceIds() != null
                    ? config.getSonosDeviceIds()
                    : List.of();
            sonosPlaybackService.pause(deviceIds);
        }
    }

    private JobKey alarmJobKey(Long alarmId) {
        return new JobKey("alarm-" + alarmId, ALARM_GROUP);
    }

    private JobKey snoozeJobKey(Long alarmId) {
        return new JobKey("snooze-" + alarmId, SNOOZE_GROUP);
    }
}
