package org.gregochr.liminal.service.live;

import org.gregochr.liminal.model.Alarm;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * An opaque mark of a user's alarms as {@code GET /api/alarms} lists them: it differs whenever the list does. It is
 * made from the rows alone, so it is the same after a restart.
 */
final class AlarmMark {

    private AlarmMark() {
    }

    /** The mark of these rows, in whatever order they and their days were read. */
    static String of(List<Alarm> alarms) {
        String listed = alarms.stream().sorted(Comparator.comparing(Alarm::getId)).map(AlarmMark::row).toList()
            .toString();
        return UUID.nameUUIDFromBytes(listed.getBytes(StandardCharsets.UTF_8)).toString();
    }

    private static List<Object> row(Alarm alarm) {
        return Arrays.asList(alarm.getId(), alarm.getAlarmType(),
            alarm.getDays() == null ? null : alarm.getDays().stream().sorted().toList(), alarm.getDate(),
            alarm.getWakeTime(), alarm.getStartVolume(), alarm.getTargetVolume(), alarm.getRampDurationMinutes(),
            alarm.getEnabled());
    }
}
