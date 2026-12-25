package org.gregochr.liminal.service.alarm;

import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.model.AlarmType;
import org.gregochr.liminal.properties.SchedulingProperties;
import org.quartz.CronScheduleBuilder;
import org.quartz.Trigger;
import org.quartz.TriggerBuilder;
import org.springframework.stereotype.Component;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.TimeZone;
import java.util.stream.Collectors;

/** When alarms are due, in the configured zone. */
@Component
public class AlarmTimes {

    private static final int DAY_LETTERS = 3;

    private final ZoneId zone;

    /** Makes it for the configured zone. */
    public AlarmTimes(SchedulingProperties properties) {
        this.zone = properties.getTimezone();
    }

    /** The zone alarm times are read in. */
    public ZoneId zone() {
        return zone;
    }

    /** The one time a one-off is due. */
    public Instant oneOffDue(Alarm alarm) {
        return alarm.getDate().atTime(alarm.getWakeTime()).atZone(zone).toInstant();
    }

    /** The days once each, Monday first. */
    public List<DayOfWeek> weekOrder(List<DayOfWeek> days) {
        return days == null ? List.of() : days.stream().distinct().sorted().toList();
    }

    /** A repeating alarm's Quartz cron expression; one with no days rings daily rather than never. */
    public String cron(Alarm alarm) {
        String days = weekOrder(alarm.getDays()).stream()
            .map(day -> day.name().substring(0, DAY_LETTERS).toUpperCase(Locale.ROOT))
            .collect(Collectors.joining(","));
        return "0 " + alarm.getWakeTime().getMinute() + " " + alarm.getWakeTime().getHour() + " ? * "
            + (days.isEmpty() ? "*" : days);
    }

    /** When a repeating alarm is next due after a time; empty for a one-off. */
    public Optional<Instant> nextAfter(Alarm alarm, Instant after) {
        if (alarm.getAlarmType() != AlarmType.RECURRING) {
            return Optional.empty();
        }
        Date from = Date.from(after);
        Trigger trigger = TriggerBuilder.newTrigger()
            .withSchedule(CronScheduleBuilder.cronSchedule(cron(alarm)).inTimeZone(TimeZone.getTimeZone(zone)))
            .startAt(from)
            .build();
        return Optional.ofNullable(trigger.getFireTimeAfter(from)).map(Date::toInstant);
    }

    /** What a schedule was built from: if this differs, the schedule is out of date. */
    public String fingerprint(Alarm alarm) {
        return alarm.getAlarmType() + "|" + alarm.getDate() + "|" + alarm.getWakeTime() + "|"
            + weekOrder(alarm.getDays()) + "|" + zone;
    }
}
