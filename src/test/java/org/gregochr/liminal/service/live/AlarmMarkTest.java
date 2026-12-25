package org.gregochr.liminal.service.live;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.model.AlarmType;
import org.junit.jupiter.api.Test;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;

class AlarmMarkTest {

    private static Alarm alarm(long id) {
        return Alarm.builder().id(id).alarmType(AlarmType.RECURRING).days(List.of(DayOfWeek.MONDAY, DayOfWeek.FRIDAY))
            .wakeTime(LocalTime.of(7, 0)).startVolume(5).targetVolume(30).rampDurationMinutes(10).enabled(true)
            .build();
    }

    @Test
    void everyFieldTheListShowsChangesTheMark() {
        Map<String, Consumer<Alarm>> changes = Map.of(
            "id", alarm -> alarm.setId(2L),
            "alarmType", alarm -> alarm.setAlarmType(AlarmType.ONE_OFF),
            "days", alarm -> alarm.setDays(List.of(DayOfWeek.MONDAY)),
            "date", alarm -> alarm.setDate(LocalDate.of(2026, 3, 2)),
            "wakeTime", alarm -> alarm.setWakeTime(LocalTime.of(7, 1)),
            "startVolume", alarm -> alarm.setStartVolume(6),
            "targetVolume", alarm -> alarm.setTargetVolume(31),
            "rampDurationMinutes", alarm -> alarm.setRampDurationMinutes(11),
            "enabled", alarm -> alarm.setEnabled(false));
        String before = AlarmMark.of(List.of(alarm(1)));

        changes.forEach((field, change) -> {
            Alarm changed = alarm(1);
            change.accept(changed);
            assertThat(AlarmMark.of(List.of(changed))).as(field).isNotEqualTo(before);
        });

        // A field added to what GET /api/alarms returns must be added to the mark, and above.
        ObjectMapper json = new ObjectMapper().findAndRegisterModules();
        assertThat(json.valueToTree(alarm(1)).properties()).extracting(Map.Entry::getKey)
            .containsExactlyInAnyOrderElementsOf(changes.keySet());
    }

    @Test
    void theOrderRowsAndDaysAreReadInMakesNoDifferenceAndAnEmptyListHasAMarkOfItsOwn() {
        Alarm turned = alarm(1);
        turned.setDays(List.of(DayOfWeek.FRIDAY, DayOfWeek.MONDAY));

        assertThat(AlarmMark.of(List.of(alarm(2), turned))).isEqualTo(AlarmMark.of(List.of(alarm(1), alarm(2))));
        assertThat(AlarmMark.of(List.of())).isNotBlank().isNotEqualTo(AlarmMark.of(List.of(alarm(1))));
    }
}
