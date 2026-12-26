package org.gregochr.liminal.session;

import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.model.AlarmType;
import org.gregochr.liminal.model.Choice;
import org.gregochr.liminal.model.PlaybackConfig;
import org.gregochr.liminal.repository.AlarmRepository;
import org.gregochr.liminal.repository.PlaybackConfigRepository;
import org.gregochr.liminal.repository.UserRepository;
import org.gregochr.liminal.service.alarm.AlarmSchedule;
import org.gregochr.liminal.service.alarm.AlarmService;
import org.quartz.JobKey;
import org.quartz.Scheduler;
import org.quartz.SchedulerException;
import org.quartz.TriggerKey;
import org.quartz.impl.matchers.GroupMatcher;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.List;

/** The settings and alarms of the signed-in user, and the Quartz triggers that fire them. */
final class EndToEndHome {

    private static final Choice RADIO = new Choice("radio_one", "Radio One");

    private final EndToEndApp app;
    private final EndToEndClient client;
    private final Clock clock;

    EndToEndHome(EndToEndApp app, EndToEndClient client, Clock clock) {
        this.app = app;
        this.client = client;
        this.clock = clock;
    }

    private void settings(long userId, String... rooms) {
        app.bean(TransactionTemplate.class).executeWithoutResult(status -> {
            PlaybackConfig config = app.bean(PlaybackConfigRepository.class).findByUserId(userId).orElseGet(() ->
                PlaybackConfig.builder().user(app.bean(UserRepository.class).getReferenceById(userId)).build());
            config.getSonosRooms().clear();
            config.getSonosRooms().addAll(List.of(rooms).stream().map(key -> new Choice(key, key)).toList());
            config.setWakeFavourite(RADIO);
            config.setSleepFavourite(RADIO);
            config.setSleepMinutes(30);
            config.setHueEnabled(true);
            config.getHueGroups().clear();
            config.getHueGroups().add(new Choice("rooms/lamps", "Lamps"));
            app.bean(PlaybackConfigRepository.class).save(config);
        });
    }

    long signedUpWithRooms() {
        long userId = client.userId();
        settings(userId, "lounge", "bed1");
        return userId;
    }

    private static Alarm alarm(AlarmType type, LocalDateTime at) {
        return Alarm.builder().alarmType(type)
            .date(type == AlarmType.ONE_OFF ? at.toLocalDate() : null)
            .days(type == AlarmType.ONE_OFF ? null : List.of(DayOfWeek.values()))
            .wakeTime(at.toLocalTime()).startVolume(10).targetVolume(40).rampDurationMinutes(20).enabled(true)
            .build();
    }

    private LocalDateTime minute() {
        return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC).truncatedTo(ChronoUnit.MINUTES);
    }

    /** A repeating alarm twelve hours off, which a test fires by hand. */
    long daily() {
        return app.bean(AlarmService.class)
            .create(client.userId(), alarm(AlarmType.RECURRING, minute().plusHours(12))).getId();
    }

    /** A one-off that is already due, so that Quartz fires it from its trigger at once. */
    long dueOneOff(long userId) {
        Alarm wanted = alarm(AlarmType.ONE_OFF, minute().minusMinutes(1));
        wanted.setUser(app.bean(UserRepository.class).getReferenceById(userId));
        app.bean(TransactionTemplate.class).executeWithoutResult(status ->
            app.bean(AlarmSchedule.class).set(app.bean(AlarmRepository.class).save(wanted)));
        return wanted.getId();
    }

    void trigger(long alarmId) throws SchedulerException {
        app.bean(Scheduler.class).triggerJob(JobKey.jobKey("alarm-" + alarmId, "alarms"));
    }

    void rescheduleSnooze(long alarmId, Instant at) throws SchedulerException {
        Scheduler quartz = app.bean(Scheduler.class);
        TriggerKey key = quartz.getTriggerKeys(GroupMatcher.anyTriggerGroup()).stream()
            .filter(found -> found.getName().equals("snooze-" + alarmId)).findFirst().orElseThrow();
        quartz.rescheduleJob(key, quartz.getTrigger(key).getTriggerBuilder().startAt(Date.from(at)).build());
    }
}
