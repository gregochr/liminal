package org.gregochr.liminal.service.alarm;

import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.model.AlarmType;
import org.gregochr.liminal.properties.SchedulingProperties;
import org.junit.jupiter.api.Test;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class AlarmTimesTest {

    private final AlarmTimes times = times("Europe/London");

    static AlarmTimes times(String zone) {
        SchedulingProperties properties = new SchedulingProperties();
        properties.setTimezone(ZoneId.of(zone));
        return new AlarmTimes(properties);
    }

    private static Alarm alarm(AlarmType type, List<DayOfWeek> days, LocalDate date) {
        return Alarm.builder().alarmType(type).days(days).date(date).wakeTime(LocalTime.of(7, 30)).build();
    }

    @Test
    void aOneOffIsDueAtItsLocalTime() {
        assertThat(times.oneOffDue(alarm(AlarmType.ONE_OFF, List.of(), LocalDate.of(2026, 7, 1))))
            .isEqualTo(Instant.parse("2026-07-01T06:30:00Z"));
    }

    @Test
    void daysAreInWeekOrderOnceEach() {
        Alarm alarm = alarm(AlarmType.RECURRING,
            List.of(DayOfWeek.SUNDAY, DayOfWeek.MONDAY, DayOfWeek.SUNDAY), null);

        assertThat(times.weekOrder(alarm.getDays())).containsExactly(DayOfWeek.MONDAY, DayOfWeek.SUNDAY);
        assertThat(times.weekOrder(null)).isEmpty();
        assertThat(times.cron(alarm)).isEqualTo("0 30 7 ? * MON,SUN");
    }

    @Test
    void anAlarmWithNoDaysRingsDailyRatherThanNever() {
        assertThat(times.cron(alarm(AlarmType.RECURRING, List.of(), null))).isEqualTo("0 30 7 ? * *");
    }

    @Test
    void theNextTimeFollowsTheZone() {
        Alarm alarm = alarm(AlarmType.RECURRING, List.of(DayOfWeek.MONDAY), null);

        assertThat(times.nextAfter(alarm, Instant.parse("2026-03-23T07:30:00Z")))
            .contains(Instant.parse("2026-03-30T06:30:00Z"));
        assertThat(times.nextAfter(alarm(AlarmType.ONE_OFF, null, LocalDate.of(2026, 7, 1)), Instant.EPOCH))
            .isEmpty();
    }

    @Test
    void theFingerprintChangesWithAnythingTheScheduleIsBuiltFrom() {
        Alarm alarm = alarm(AlarmType.RECURRING, List.of(DayOfWeek.MONDAY, DayOfWeek.FRIDAY), null);
        String base = times.fingerprint(alarm);
        Alarm reordered = alarm(AlarmType.RECURRING, List.of(DayOfWeek.FRIDAY, DayOfWeek.MONDAY), null);

        assertThat(times.fingerprint(reordered)).isEqualTo(base);
        assertThat(times.fingerprint(alarm(AlarmType.RECURRING, List.of(DayOfWeek.MONDAY), null))).isNotEqualTo(base);
        assertThat(times.fingerprint(alarm(AlarmType.ONE_OFF, alarm.getDays(), null))).isNotEqualTo(base);
        assertThat(times.fingerprint(alarm(AlarmType.RECURRING, alarm.getDays(), LocalDate.EPOCH)))
            .isNotEqualTo(base);
        assertThat(times("UTC").fingerprint(alarm)).isNotEqualTo(base);
        alarm.setWakeTime(LocalTime.of(7, 31));
        assertThat(times.fingerprint(alarm)).isNotEqualTo(base);
        assertThat(times.zone()).isEqualTo(ZoneId.of("Europe/London"));
    }
}
