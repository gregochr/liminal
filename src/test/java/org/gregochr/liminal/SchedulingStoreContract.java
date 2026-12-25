package org.gregochr.liminal;

import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.model.AlarmType;
import org.gregochr.liminal.repository.AlarmRepository;
import org.gregochr.liminal.repository.UserRepository;
import org.gregochr.liminal.service.UserService;
import org.gregochr.liminal.service.alarm.AlarmLocks;
import org.gregochr.liminal.service.alarm.AlarmSchedule;
import org.gregochr.liminal.service.alarm.AlarmService;
import org.gregochr.liminal.service.settings.SettingsRequest;
import org.gregochr.liminal.service.settings.SettingsService;
import org.gregochr.liminal.support.FakeEngine;
import org.gregochr.liminal.support.FakeEngineConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.quartz.JobKey;
import org.quartz.Scheduler;
import org.quartz.SchedulerException;
import org.quartz.Trigger;
import org.quartz.TriggerKey;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.Set;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The whole app over the real Quartz JDBC store: what survives a restart and what is rung after one. What a changed or
 * broken schedule does is added by {@link SchedulingBreakageContract}, which each database runs along with these.
 */
abstract class SchedulingStoreContract {

    /** Arguments that point the app at a database of this name, empty the first time and kept after. */
    abstract List<String> database(String name);

    ConfigurableApplicationContext start(String database) {
        List<String> args = new ArrayList<>(List.of("--server.port=0", "--liminal.timezone=UTC",
            "--spring.jpa.hibernate.ddl-auto=update", "--home-control.sonos-url=http://127.0.0.1:1",
            "--home-control.hue-url=http://127.0.0.1:1"));
        args.addAll(database(database));
        // Spring finds a scheduler's database by its name: one name for two databases sends one app into the other's.
        args.add("--spring.quartz.scheduler-name=" + database);
        return new SpringApplicationBuilder(LiminalApplication.class, FakeEngineConfig.class)
            .profiles("test")
            .run(args.toArray(String[]::new));
    }

    static String fresh() {
        return "s" + UUID.randomUUID().toString().replace("-", "");
    }

    static Alarm daily(LocalTime at) {
        return Alarm.builder().alarmType(AlarmType.RECURRING).days(List.of(DayOfWeek.values())).wakeTime(at)
            .startVolume(5).targetVolume(30).rampDurationMinutes(10).enabled(true).build();
    }

    static Alarm oneOff(LocalDateTime at) {
        return Alarm.builder().alarmType(AlarmType.ONE_OFF).date(at.toLocalDate()).wakeTime(at.toLocalTime())
            .startVolume(5).targetVolume(30).rampDurationMinutes(10).enabled(true).build();
    }

    static LocalDateTime now() {
        return LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MINUTES);
    }

    static long user(ConfigurableApplicationContext app) {
        return app.getBean(UserService.class)
            .register("u" + UUID.randomUUID().toString().substring(0, 8), "A", "a-long-password").getId();
    }

    static FakeEngine.Firing nextFiring(ConfigurableApplicationContext app) throws InterruptedException {
        FakeEngine.Firing firing = app.getBean(FakeEngine.class).firings.poll(20, TimeUnit.SECONDS);
        assertThat(firing).isNotNull();
        return firing;
    }

    private static TriggerKey triggerKey(long alarmId) {
        return TriggerKey.triggerKey("trigger-" + alarmId, "alarms");
    }

    static Trigger trigger(ConfigurableApplicationContext app, long alarmId) throws SchedulerException {
        return app.getBean(Scheduler.class).getTrigger(triggerKey(alarmId));
    }

    /** Has a trigger start in the past, as though the app had not been there when it fell due. */
    static void startsAt(ConfigurableApplicationContext app, long alarmId, Instant at)
            throws SchedulerException {
        Scheduler quartz = app.getBean(Scheduler.class);
        TriggerKey key = triggerKey(alarmId);
        quartz.rescheduleJob(key, quartz.getTrigger(key).getTriggerBuilder().startAt(Date.from(at)).build());
    }


    @Test
    void anAppRunningBesideAnotherWithItsOwnDatabaseGetsEveryFiringOfItsOwn() throws Exception {
        try (ConfigurableApplicationContext first = start(fresh());
                ConfigurableApplicationContext second = start(fresh())) {
            AlarmService alarms = first.getBean(AlarmService.class);
            long userId = user(first);
            Set<Long> set = new HashSet<>();
            for (int i = 0; i < 20; i++) {
                set.add(alarms.create(userId, oneOff(now().plusDays(1))).getId());
            }
            for (long id : set) {
                startsAt(first, id, Instant.now().minusSeconds(5));
            }

            Set<Long> rung = new HashSet<>();
            for (int i = 0; i < 20; i++) {
                rung.add(nextFiring(first).alarmId());
            }

            assertThat(rung).isEqualTo(set);
            assertThat(second.getBean(FakeEngine.class).firings).isEmpty();
        }
    }

    @ParameterizedTest
    @ValueSource(longs = {5, 30, 3 * 24 * 60})
    void anAlarmSleptThroughIsRungOnceAfterTheRestartWithTheTimeItWasLastDue(long minutesDown) throws Exception {
        String database = fresh();
        Instant missed = now().toInstant(ZoneOffset.UTC).minus(Duration.ofMinutes(minutesDown));
        Instant lastDue = missed.plus(Duration.ofDays(
            Duration.between(missed, Instant.now().minusSeconds(1)).toDays()));
        long id;
        long userId;
        try (ConfigurableApplicationContext first = start(database)) {
            userId = user(first);
            id = first.getBean(AlarmService.class)
                .create(userId, daily(LocalTime.ofInstant(missed, ZoneOffset.UTC))).getId();
            first.getBean(Scheduler.class).standby();
            startsAt(first, id, missed.minusSeconds(30));
        }

        try (ConfigurableApplicationContext second = start(database)) {
            FakeEngine.Firing firing = nextFiring(second);

            assertThat(firing.alarmId()).isEqualTo(id);
            assertThat(firing.userId()).isEqualTo(userId);
            assertThat(firing.due()).isEqualTo(lastDue);
            // Under the alarm's lock, as a snooze is taken: the firing still holds it while it cancels a waiting one.
            second.getBean(AlarmLocks.class).run(id,
                () -> second.getBean(AlarmSchedule.class).snooze(id, userId, lastDue.plusSeconds(1)));
            assertThat(nextFiring(second).due()).isEqualTo(lastDue.plusSeconds(1));
            assertThat(trigger(second, id).getNextFireTime()).isAfter(new Date());
        }
    }

    @Test
    void aOneOffSleptThroughIsRungAfterTheRestartAndSwitchedOff() throws Exception {
        String database = fresh();
        LocalDateTime due = now().minusMinutes(5);
        long id;
        try (ConfigurableApplicationContext first = start(database)) {
            long userId = user(first);
            first.getBean(Scheduler.class).standby();
            Alarm alarm = oneOff(due);
            alarm.setUser(first.getBean(UserRepository.class).getReferenceById(userId));
            first.getBean(TransactionTemplate.class).executeWithoutResult(status ->
                first.getBean(AlarmSchedule.class).set(first.getBean(AlarmRepository.class).save(alarm)));
            id = alarm.getId();
        }

        try (ConfigurableApplicationContext second = start(database)) {
            CountDownLatch ran = SchedulingProbe.executions(second.getBean(Scheduler.class), 1);

            assertThat(nextFiring(second).due()).isEqualTo(due.toInstant(ZoneOffset.UTC));
            ran.await(5, TimeUnit.SECONDS);
            second.getBean(Scheduler.class).standby();
            assertThat(second.getBean(AlarmRepository.class).findById(id).orElseThrow().getEnabled()).isFalse();
        }
    }

    @Test
    void aFiringCutShortByARestartIsFiredAgainWithTheSameDueTime() throws Exception {
        String database = fresh();
        FakeEngine.Firing cutShort;
        long id;
        try (ConfigurableApplicationContext first = start(database)) {
            first.getBean(FakeEngine.class).settleAtOnce = false;
            id = first.getBean(AlarmService.class)
                .create(user(first), daily(LocalTime.now(ZoneOffset.UTC).plusHours(12))).getId();
            first.getBean(Scheduler.class).triggerJob(JobKey.jobKey("alarm-" + id, "alarms"));
            cutShort = nextFiring(first);
        }

        try (ConfigurableApplicationContext second = start(database)) {
            FakeEngine.Firing again = nextFiring(second);

            assertThat(again.alarmId()).isEqualTo(id);
            assertThat(again.due()).isEqualTo(cutShort.due());
        }
    }

    @Test
    void anAlarmStoppedAsItFiredIsNotRungAgainByTheRecoveryAfterARestart() throws Exception {
        String database = fresh();
        long id;
        try (ConfigurableApplicationContext first = start(database)) {
            first.getBean(FakeEngine.class).settleAtOnce = false;
            long userId = user(first);
            id = first.getBean(AlarmService.class)
                .create(userId, daily(LocalTime.now(ZoneOffset.UTC).plusHours(12))).getId();
            first.getBean(Scheduler.class).triggerJob(JobKey.jobKey("alarm-" + id, "alarms"));
            nextFiring(first);

            first.getBean(AlarmService.class).stop(userId, id);
        }

        try (ConfigurableApplicationContext second = start(database)) {
            SchedulingProbe.awaitNoneUnderWay(second);

            assertThat(second.getBean(FakeEngine.class).firings).isEmpty();
        }
    }



    @Test
    void savingAnEditDoesNotTakeBackAStop() {
        try (ConfigurableApplicationContext app = start(fresh())) {
            AlarmService alarms = app.getBean(AlarmService.class);
            long userId = user(app);
            long id = alarms.create(userId, daily(LocalTime.NOON)).getId();
            AlarmRepository rows = app.getBean(AlarmRepository.class);
            Alarm readBefore = rows.findById(id).orElseThrow();

            alarms.stop(userId, id);
            readBefore.setTargetVolume(31);
            rows.save(readBefore);

            assertThat(rows.findById(id).orElseThrow().getStoppedAt()).isNotNull();
        }
    }

    @Test
    void settingsAreKeptAcrossARestart() {
        String database = fresh();
        long userId;
        try (ConfigurableApplicationContext first = start(database)) {
            userId = user(first);
            first.getBean(SettingsService.class).save(userId,
                new SettingsRequest(false, List.of(), null, null, 45, "logarithmic", false, List.of()));
        }

        try (ConfigurableApplicationContext second = start(database)) {
            assertThat(second.getBean(SettingsService.class).get(userId).sleepMinutes()).isEqualTo(45);
        }
    }
}
