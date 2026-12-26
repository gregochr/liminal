package org.gregochr.liminal.controller;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.model.AlarmType;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

/**
 * What a person may choose for an alarm, as the form posts it. Anything else in the body is ignored: it has no way to
 * name an owner or to say when the alarm was stopped.
 *
 * @param id never used, as the alarm to change is named in the path; it is here so that an id that is not a number is
 *     still refused as a body that cannot be read
 * @param alarmType recurring or one-off
 * @param days the days of a recurring alarm
 * @param date the day of a one-off
 * @param wakeTime when it rings
 * @param startVolume the volume the ramp starts at
 * @param targetVolume the volume the ramp ends at
 * @param rampDurationMinutes how long the ramp takes
 * @param enabled whether it is on; not said is on
 */
public record AlarmRequest(
        Long id,
        AlarmType alarmType,
        List<DayOfWeek> days,
        LocalDate date,
        @NotNull(message = Alarm.NO_WAKE_TIME)
        LocalTime wakeTime,
        @NotNull(message = Alarm.NO_START_VOLUME)
        @Min(value = Alarm.MIN_VOLUME, message = Alarm.START_VOLUME_RANGE)
        @Max(value = Alarm.MAX_VOLUME, message = Alarm.START_VOLUME_RANGE)
        Integer startVolume,
        @NotNull(message = Alarm.NO_TARGET_VOLUME)
        @Min(value = Alarm.MIN_VOLUME, message = Alarm.TARGET_VOLUME_RANGE)
        @Max(value = Alarm.MAX_VOLUME, message = Alarm.TARGET_VOLUME_RANGE)
        Integer targetVolume,
        @NotNull(message = Alarm.NO_RAMP_MINUTES)
        @Min(value = Alarm.MIN_RAMP_MINUTES, message = Alarm.RAMP_MINUTES_RANGE)
        @Max(value = Alarm.MAX_RAMP_MINUTES, message = Alarm.RAMP_MINUTES_RANGE)
        Integer rampDurationMinutes,
        Boolean enabled) {

    /** A new alarm holding these choices, with no id and no owner. */
    Alarm toAlarm() {
        return Alarm.builder()
            .alarmType(alarmType)
            .days(days)
            .date(date)
            .wakeTime(wakeTime)
            .startVolume(startVolume)
            .targetVolume(targetVolume)
            .rampDurationMinutes(rampDurationMinutes)
            .enabled(enabled == null || enabled)
            .build();
    }
}
