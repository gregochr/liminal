package org.gregochr.liminal.service;

import org.gregochr.liminal.properties.SchedulingProperties;
import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.model.AlarmType;
import org.gregochr.liminal.model.User;
import org.gregochr.liminal.repository.AlarmRepository;
import org.gregochr.liminal.repository.PlaybackConfigRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.quartz.CronTrigger;
import org.quartz.Scheduler;
import org.quartz.Trigger;
import org.quartz.spi.OperableTrigger;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Date;
import java.util.List;
import java.util.TimeZone;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Pins <em>when</em> an alarm fires, not what the cron string looks like.
 *
 * <p>The defect: alarms were scheduled in the JVM default zone, which is UTC in the production
 * container, so a 07:00 alarm fired at 08:00 local through British Summer Time. Nothing logged
 * it, because to the JVM it fired exactly on time. Asserting that a cron string "contains a
 * timezone" would prove nothing about that; asserting on the computed next fire time does.
 *
 * <p>Each test forces the JVM default zone to UTC to reproduce the container, regardless of the
 * zone of whatever machine runs the suite — on a developer laptop in London the bug would
 * otherwise be invisible.
 */
class SchedulerServiceTimezoneTest {

    private static final ZoneId LONDON = ZoneId.of("Europe/London");
    private static final long ALARM_ID = 3L;
    private static final long OWNER_ID = 999L;
    private static final LocalTime SEVEN_AM = LocalTime.of(7, 0);

    private TimeZone originalDefault;

    @BeforeEach
    void simulateUtcContainer() {
        originalDefault = TimeZone.getDefault();
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
    }

    @AfterEach
    void restoreDefaultZone() {
        TimeZone.setDefault(originalDefault);
    }

    // -- RECURRING (cron) --

    @Test
    void recurringAlarmFiresAtSevenLocalDuringBritishSummerTime() {
        // Wednesday 1 July 2026: London is on BST (UTC+1), so 07:00 local is 06:00Z.
        Trigger trigger = serviceIn(LONDON).buildTrigger(recurring(SEVEN_AM, List.of(DayOfWeek.WEDNESDAY)));

        Date next = nextFire(trigger, Instant.parse("2026-07-01T00:00:00Z"));

        assertThat(next.toInstant()).isEqualTo(Instant.parse("2026-07-01T06:00:00Z"));
        assertThat(next.toInstant().atZone(LONDON).toLocalTime()).isEqualTo(SEVEN_AM);
    }

    @Test
    void recurringAlarmFiresAtSevenLocalDuringGreenwichMeanTime() {
        // Wednesday 6 January 2027: GMT, so local and UTC coincide. Guards against "fixing"
        // summer by hard-coding a one-hour offset.
        Trigger trigger = serviceIn(LONDON).buildTrigger(recurring(SEVEN_AM, List.of(DayOfWeek.WEDNESDAY)));

        Date next = nextFire(trigger, Instant.parse("2027-01-06T00:00:00Z"));

        assertThat(next.toInstant()).isEqualTo(Instant.parse("2027-01-06T07:00:00Z"));
        assertThat(next.toInstant().atZone(LONDON).toLocalTime()).isEqualTo(SEVEN_AM);
    }

    @Test
    void recurringAlarmStaysAtSevenLocalAcrossSpringForward() {
        // Clocks go forward at 01:00Z on Sunday 29 March 2026. Saturday's 07:00 is GMT
        // (07:00Z), Sunday's is BST (06:00Z): the gap between them is 23 hours, not 24.
        Trigger trigger = serviceIn(LONDON).buildTrigger(recurring(SEVEN_AM, allDays()));

        Instant saturday = nextFire(trigger, Instant.parse("2026-03-27T12:00:00Z")).toInstant();
        Instant sunday = nextFire(trigger, saturday).toInstant();

        assertThat(saturday).isEqualTo(Instant.parse("2026-03-28T07:00:00Z"));
        assertThat(sunday).isEqualTo(Instant.parse("2026-03-29T06:00:00Z"));
        assertThat(Duration.between(saturday, sunday)).isEqualTo(Duration.ofHours(23));
    }

    @Test
    void recurringAlarmStaysAtSevenLocalAcrossFallBack() {
        // Clocks go back at 01:00Z on Sunday 25 October 2026. Saturday's 07:00 is BST
        // (06:00Z), Sunday's is GMT (07:00Z): 25 hours apart.
        Trigger trigger = serviceIn(LONDON).buildTrigger(recurring(SEVEN_AM, allDays()));

        Instant saturday = nextFire(trigger, Instant.parse("2026-10-24T00:00:00Z")).toInstant();
        Instant sunday = nextFire(trigger, saturday).toInstant();

        assertThat(saturday).isEqualTo(Instant.parse("2026-10-24T06:00:00Z"));
        assertThat(sunday).isEqualTo(Instant.parse("2026-10-25T07:00:00Z"));
        assertThat(Duration.between(saturday, sunday)).isEqualTo(Duration.ofHours(25));
    }

    @Test
    void cronTriggerCarriesTheConfiguredZone() {
        CronTrigger trigger = (CronTrigger) serviceIn(LONDON).buildTrigger(recurring(SEVEN_AM, allDays()));

        assertThat(trigger.getTimeZone().toZoneId()).isEqualTo(LONDON);
    }

    @ParameterizedTest
    @ValueSource(strings = {"UTC", "Asia/Tokyo", "America/New_York", "Europe/London"})
    void recurringFireTimeDoesNotDependOnTheJvmDefaultZone(String jvmZone) {
        // The point of making the zone explicit: whatever the container happens to default
        // to, the alarm lands on the same instant.
        TimeZone.setDefault(TimeZone.getTimeZone(jvmZone));

        Trigger trigger = serviceIn(LONDON).buildTrigger(recurring(SEVEN_AM, List.of(DayOfWeek.WEDNESDAY)));
        Date next = nextFire(trigger, Instant.parse("2026-07-01T00:00:00Z"));

        assertThat(next.toInstant()).isEqualTo(Instant.parse("2026-07-01T06:00:00Z"));
    }

    @Test
    void theConfiguredZoneIsHonouredNotHardCodedToLondon() {
        ZoneId newYork = ZoneId.of("America/New_York");

        Trigger trigger = serviceIn(newYork).buildTrigger(recurring(SEVEN_AM, List.of(DayOfWeek.WEDNESDAY)));
        Date next = nextFire(trigger, Instant.parse("2026-07-01T00:00:00Z"));

        // 07:00 EDT (UTC-4) is 11:00Z.
        assertThat(next.toInstant()).isEqualTo(Instant.parse("2026-07-01T11:00:00Z"));
    }

    // -- ONE_OFF --

    @Test
    void oneOffAlarmOnABritishSummerTimeDateFiresAtSevenLocal() {
        Trigger trigger = serviceIn(LONDON).buildTrigger(oneOff(SEVEN_AM, LocalDate.of(2026, 7, 15)));

        assertThat(trigger.getStartTime().toInstant()).isEqualTo(Instant.parse("2026-07-15T06:00:00Z"));
        assertThat(trigger.getStartTime().toInstant().atZone(LONDON).toLocalTime()).isEqualTo(SEVEN_AM);
    }

    @Test
    void oneOffAlarmOnAGreenwichMeanTimeDateFiresAtSevenLocal() {
        Trigger trigger = serviceIn(LONDON).buildTrigger(oneOff(SEVEN_AM, LocalDate.of(2027, 1, 15)));

        assertThat(trigger.getStartTime().toInstant()).isEqualTo(Instant.parse("2027-01-15T07:00:00Z"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"UTC", "Asia/Tokyo", "America/New_York"})
    void oneOffFireTimeDoesNotDependOnTheJvmDefaultZone(String jvmZone) {
        TimeZone.setDefault(TimeZone.getTimeZone(jvmZone));

        Trigger trigger = serviceIn(LONDON).buildTrigger(oneOff(SEVEN_AM, LocalDate.of(2026, 7, 15)));

        assertThat(trigger.getStartTime().toInstant()).isEqualTo(Instant.parse("2026-07-15T06:00:00Z"));
    }

    @Test
    void defaultConfigurationIsLondon() {
        assertThat(new SchedulingProperties().getTimezone()).isEqualTo(LONDON);
    }

    // -- Helpers --

    private SchedulerService serviceIn(ZoneId zone) {
        SchedulingProperties properties = new SchedulingProperties();
        properties.setTimezone(zone);
        return new SchedulerService(mock(Scheduler.class), mock(SonosPlaybackService.class),
                mock(SpotifyPlaybackService.class), mock(PlaybackConfigRepository.class),
                mock(AlarmRepository.class), mock(SseEmitterService.class), properties);
    }

    /**
     * The next time Quartz would fire the trigger after {@code after}. A freshly built trigger
     * starts "now" and will not report fire times before its start, so the start is moved back
     * to let the schedule be evaluated at dates in both halves of the year.
     */
    private static Date nextFire(Trigger trigger, Instant after) {
        ((OperableTrigger) trigger).setStartTime(Date.from(Instant.parse("2020-01-01T00:00:00Z")));
        return trigger.getFireTimeAfter(Date.from(after));
    }

    private static List<DayOfWeek> allDays() {
        return List.of(DayOfWeek.values());
    }

    private static Alarm recurring(LocalTime time, List<DayOfWeek> days) {
        return Alarm.builder()
                .id(ALARM_ID)
                .user(User.builder().id(OWNER_ID).build())
                .alarmType(AlarmType.RECURRING)
                .wakeTime(time)
                .days(days)
                .startVolume(10)
                .targetVolume(60)
                .rampDurationMinutes(30)
                .enabled(true)
                .build();
    }

    private static Alarm oneOff(LocalTime time, LocalDate date) {
        return Alarm.builder()
                .id(ALARM_ID)
                .user(User.builder().id(OWNER_ID).build())
                .alarmType(AlarmType.ONE_OFF)
                .wakeTime(time)
                .date(date)
                .startVolume(10)
                .targetVolume(60)
                .rampDurationMinutes(30)
                .enabled(true)
                .build();
    }
}
