package org.gregochr.liminal.service.alarm;

import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.model.AlarmType;
import org.gregochr.liminal.service.FieldsException;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** What makes an alarm that can ring: it has a time to the minute, and either days or a date still to come. */
@Component
public class AlarmRules {

    private final AlarmTimes times;
    private final Clock clock;

    /** Makes it. */
    public AlarmRules(AlarmTimes times, Clock clock) {
        this.times = times;
        this.clock = clock;
    }

    /** Refuses an alarm that could never ring. */
    public void check(Alarm alarm) {
        Map<String, String> fields = new LinkedHashMap<>();
        checkTime(alarm.getWakeTime(), fields);
        boolean emptyDay = alarm.getDays() != null && alarm.getDays().stream().anyMatch(Objects::isNull);
        if (emptyDay) {
            fields.put("days", "One of the days is empty. Choose the days again.");
        }
        if (alarm.getAlarmType() == null) {
            fields.put("alarmType", "Choose recurring or one-off.");
        } else if (alarm.getAlarmType() == AlarmType.RECURRING) {
            if (!emptyDay && times.weekOrder(alarm.getDays()).isEmpty()) {
                fields.put("days", "Choose at least one day.");
            }
        } else if (alarm.getDate() == null) {
            fields.put("date", "Choose a date.");
        } else if (alarm.getWakeTime() != null && !times.oneOffDue(alarm).isAfter(clock.instant())) {
            fields.put("date", "That time has already passed.");
        }
        if (!fields.isEmpty()) {
            throw new FieldsException(fields);
        }
    }

    private static void checkTime(LocalTime time, Map<String, String> fields) {
        if (time == null) {
            fields.put("wakeTime", "Choose a time.");
        } else if (!time.equals(time.truncatedTo(ChronoUnit.MINUTES))) {
            // A schedule is marked with the time it was built from, and a database may keep less of a time than it
            // is given, or round it: the alarm read back would then look moved, and would not ring.
            fields.put("wakeTime", "Choose a time to the minute, without seconds.");
        }
    }

    /** Copies what a person may choose onto an alarm that {@link #check} took, keeping what belongs to its type. */
    void apply(Alarm from, Alarm to) {
        boolean recurring = from.getAlarmType() == AlarmType.RECURRING;
        to.setAlarmType(from.getAlarmType());
        to.setDays(new ArrayList<>(recurring ? times.weekOrder(from.getDays()) : List.of()));
        to.setDate(recurring ? null : from.getDate());
        to.setWakeTime(from.getWakeTime());
        to.setStartVolume(from.getStartVolume());
        to.setTargetVolume(from.getTargetVolume());
        to.setRampDurationMinutes(from.getRampDurationMinutes());
        to.setEnabled(from.getEnabled() == null || from.getEnabled());
    }
}
