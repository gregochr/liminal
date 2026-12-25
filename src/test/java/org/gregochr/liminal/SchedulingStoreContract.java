package org.gregochr.liminal;

import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.model.AlarmType;
import org.gregochr.liminal.repository.AlarmRepository;
import org.gregochr.liminal.repository.UserRepository;
import org.gregochr.liminal.service.UserService;
import org.gregochr.liminal.service.alarm.AlarmJob;
import org.gregochr.liminal.service.alarm.AlarmSchedule;
import org.gregochr.liminal.service.alarm.AlarmService;
import org.gregochr.liminal.service.alarm.ScheduleCheck;
import org.gregochr.liminal.service.alarm.ScheduleException;
import org.gregochr.liminal.service.settings.SettingsRequest;
import org.gregochr.liminal.service.settings.SettingsService;
import org.gregochr.liminal.support.FakeEngine;
import org.gregochr.liminal.support.FakeEngineConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.quartz.JobBuilder;
import org.quartz.JobExecutionContext;
import org.quartz.JobKey;
import org.quartz.JobListener;
import org.quartz.Scheduler;
import org.quartz.SchedulerException;
import org.quartz.Trigger;
import org.quartz.TriggerBuilder;
import org.quartz.TriggerKey;
import org.quartz.impl.matchers.GroupMatcher;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The whole app over the real Quartz JDBC store: what survives a restart, what is rung after one, and what a schedule
 * that is changed or broken does to the other alarms. Run on H2 and on the PostgreSQL that compose uses.
 */
abstract class SchedulingStoreContract {

    /** Arguments that point the app at a database of this name, empty the first time and kept after. */
    abstract List<String> database(String name);

    /** The statement that makes the database refuse any new row in a table. */
    abstract String refuseNewRows(String table);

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

    private static String fresh() {
        return "s" + UUID.randomUUID().toString().replace("-", "");
    }

    private static Alarm daily(LocalTime at) {
        return Alarm.builder().alarmType(AlarmType.RECURRING).days(List.of(DayOfWeek.values())).wakeTime(at)
            .startVolume(5).targetVolume(30).rampDurationMinutes(10).enabled(true).build();
    }

    private static Alarm oneOff(LocalDateTime at) {
        return Alarm.builder().alarmType(AlarmType.ONE_OFF).date(at.toLocalDate()).wakeTime(at.toLocalTime())
            .startVolume(5).targetVolume(30).rampDurationMinutes(10).enabled(true).build();
    }

    private static LocalDateTime now() {
        return LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MINUTES);
    }

    private static long user(ConfigurableApplicationContext app) {
        return app.getBean(UserService.class)
            .register("u" + UUID.randomUUID().toString().substring(0, 8), "A", "a-long-password").getId();
    }

    private static FakeEngine.Firing nextFiring(ConfigurableApplicationContext app) throws InterruptedException {
        FakeEngine.Firing firing = app.getBean(FakeEngine.class).firings.poll(20, TimeUnit.SECONDS);
        assertThat(firing).isNotNull();
        return firing;
    }

    private static TriggerKey triggerKey(long alarmId) {
        return TriggerKey.triggerKey("trigger-" + alarmId, "alarms");
    }

    private static Trigger trigger(ConfigurableApplicationContext app, long alarmId) throws SchedulerException {
        return app.getBean(Scheduler.class).getTrigger(triggerKey(alarmId));
    }

    /** Has a trigger start in the past, as though the app had not been there when it fell due. */
    private static void startsAt(ConfigurableApplicationContext app, long alarmId, Instant at)
            throws SchedulerException {
        Scheduler quartz = app.getBean(Scheduler.class);
        TriggerKey key = triggerKey(alarmId);
        quartz.rescheduleJob(key, quartz.getTrigger(key).getTriggerBuilder().startAt(Date.from(at)).build());
    }

    /** Counts the jobs that have run to their end. */
    private static CountDownLatch executions(Scheduler quartz, int expected) throws SchedulerException {
        CountDownLatch done = new CountDownLatch(expected);
        quartz.getListenerManager().addJobListener(new JobListener() {
            @Override
            public String getName() {
                return "count";
            }

            @Override
            public void jobToBeExecuted(JobExecutionContext context) {
                // Only the end is counted.
            }

            @Override
            public void jobExecutionVetoed(JobExecutionContext context) {
                // Nothing vetoes.
            }

            @Override
            public void jobWasExecuted(JobExecutionContext context,
                    org.quartz.JobExecutionException failure) {
                done.countDown();
            }
        }, GroupMatcher.anyJobGroup());
        return done;
    }

    /** A statement run behind the app's back. */
    private static void sql(ConfigurableApplicationContext app, String statement, Object... values) {
        try (Connection connection = app.getBean(DataSource.class).getConnection();
                PreparedStatement prepared = connection.prepareStatement(statement)) {
            for (int i = 0; i < values.length; i++) {
                prepared.setObject(i + 1, values[i]);
            }
            prepared.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Has Quartz take an alarm's or a snooze's one-off trigger for a repeating one, so that it cannot be read. */
    private static void makeUnreadable(ConfigurableApplicationContext app, String trigger) {
        sql(app, "UPDATE QRTZ_TRIGGERS SET TRIGGER_TYPE = 'CRON' WHERE TRIGGER_NAME = ?", trigger);
    }

    /** Both alarms, fallen due, are rung: one unreadable trigger would keep either from being. */
    private static void bothRing(ConfigurableApplicationContext app, long first, long second) throws Exception {
        Scheduler quartz = app.getBean(Scheduler.class);
        quartz.standby();
        sql(app, "UPDATE QRTZ_TRIGGERS SET NEXT_FIRE_TIME = ? WHERE TRIGGER_NAME IN (?, ?)",
            Instant.now().minusSeconds(60).toEpochMilli(), "trigger-" + first, "trigger-" + second);
        quartz.start();
        assertThat(List.of(nextFiring(app).alarmId(), nextFiring(app).alarmId()))
            .containsExactlyInAnyOrder(first, second);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void anAlarmChangedBetweenOneOffAndRepeatingStillRingsAndSoDoTheOthers(boolean toRepeating) throws Exception {
        try (ConfigurableApplicationContext app = start(fresh())) {
            AlarmService alarms = app.getBean(AlarmService.class);
            long userId = user(app);
            Alarm before = toRepeating ? oneOff(now().plusDays(1)) : daily(now().toLocalTime().plusHours(12));
            Alarm after = toRepeating ? daily(now().toLocalTime().plusHours(12)) : oneOff(now().plusDays(1));
            long changed = alarms.create(userId, before).getId();
            long other = alarms.create(userId, daily(now().toLocalTime().plusHours(11))).getId();

            alarms.update(userId, changed, after);

            assertThat(trigger(app, changed)).isNotNull();
            app.getBean(ScheduleCheck.class).run();
            bothRing(app, changed, other);
        }
    }

    @Test
    void aTriggerThatCannotBeReadIsRebuiltByTheCheckAndTheOthersRingAgain() throws Exception {
        try (ConfigurableApplicationContext app = start(fresh())) {
            AlarmService alarms = app.getBean(AlarmService.class);
            long userId = user(app);
            long broken = alarms.create(userId, oneOff(now().plusDays(1))).getId();
            long other = alarms.create(userId, daily(now().toLocalTime().plusHours(11))).getId();
            makeUnreadable(app, "trigger-" + broken);
            assertThatThrownBy(() -> trigger(app, broken)).isInstanceOf(SchedulerException.class);

            app.getBean(ScheduleCheck.class).run();

            assertThat(trigger(app, broken)).isNotNull();
            bothRing(app, broken, other);
        }
    }

    @Test
    void anUnreadableTriggerThatIsNoAlarmsIsRemovedSoThatTheAlarmsRing() throws Exception {
        try (ConfigurableApplicationContext app = start(fresh())) {
            Scheduler quartz = app.getBean(Scheduler.class);
            long id = app.getBean(AlarmService.class)
                .create(user(app), daily(now().toLocalTime().plusHours(11))).getId();
            TriggerKey leftover = TriggerKey.triggerKey("recover_1", "RECOVERING_JOBS");
            TriggerKey sound = TriggerKey.triggerKey("recover_2", "RECOVERING_JOBS");
            quartz.scheduleJob(JobBuilder.newJob(AlarmJob.class).withIdentity("left").storeDurably().build(),
                TriggerBuilder.newTrigger().withIdentity(leftover).startAt(Date.from(Instant.now().plusSeconds(86_400)))
                    .build());
            quartz.scheduleJob(TriggerBuilder.newTrigger().withIdentity(sound).forJob("left")
                .startAt(Date.from(Instant.now().plusSeconds(86_400))).build());
            makeUnreadable(app, "recover_1");

            app.getBean(ScheduleCheck.class).run();

            assertThat(quartz.checkExists(leftover)).isFalse();
            assertThat(quartz.checkExists(sound)).isTrue();
            assertThat(trigger(app, id)).isNotNull();
        }
    }

    @Test
    void aSnoozeWhoseTriggerCannotBeReadRingsAtOnce() throws Exception {
        try (ConfigurableApplicationContext app = start(fresh())) {
            long userId = user(app);
            long id = app.getBean(AlarmService.class)
                .create(userId, daily(now().toLocalTime().plusHours(11))).getId();
            app.getBean(AlarmSchedule.class).snooze(id, userId, Instant.now().plusSeconds(86_400), Instant.now());
            makeUnreadable(app, "snooze-" + id);

            app.getBean(ScheduleCheck.class).run();

            assertThat(nextFiring(app).alarmId()).isEqualTo(id);
        }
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

    @Test
    void aBrokenTriggerDoesNotKeepItsAlarmFromBeingChangedOrDeleted() throws Exception {
        try (ConfigurableApplicationContext app = start(fresh())) {
            AlarmService alarms = app.getBean(AlarmService.class);
            long userId = user(app);
            long id = alarms.create(userId, oneOff(now().plusDays(1))).getId();
            makeUnreadable(app, "trigger-" + id);

            alarms.update(userId, id, oneOff(now().plusDays(2)));
            assertThat(trigger(app, id)).isNotNull();
            makeUnreadable(app, "trigger-" + id);
            alarms.delete(userId, id);

            assertThat(app.getBean(AlarmSchedule.class).alarmIds()).isEmpty();
        }
    }

    @Test
    void aRebuildThatFailsHalfWayLeavesTheScheduleAsItWas() throws Exception {
        try (ConfigurableApplicationContext app = start(fresh())) {
            long id = app.getBean(AlarmService.class)
                .create(user(app), daily(now().toLocalTime().plusHours(12))).getId();
            Alarm changed = app.getBean(AlarmRepository.class).findById(id).orElseThrow();
            Trigger before = trigger(app, id);
            sql(app, refuseNewRows("QRTZ_CRON_TRIGGERS"));
            changed.setWakeTime(changed.getWakeTime().plusHours(1));
            Alarm wanted = daily(changed.getWakeTime());
            wanted.setId(id);
            wanted.setUser(changed.getUser());

            assertThatThrownBy(() -> app.getBean(AlarmSchedule.class).repair(wanted))
                .isInstanceOf(ScheduleException.class);

            assertThat(trigger(app, id)).isNotNull();
            assertThat(trigger(app, id).getStartTime()).isEqualTo(before.getStartTime());
        }
    }

    @Test
    void aOneOffsNewDateThatCannotBeScheduledLeavesTheOldDateAndItsTrigger() throws Exception {
        try (ConfigurableApplicationContext app = start(fresh())) {
            AlarmService alarms = app.getBean(AlarmService.class);
            long userId = user(app);
            LocalDateTime due = now().plusDays(1);
            long id = alarms.create(userId, oneOff(due)).getId();
            Date before = trigger(app, id).getStartTime();
            sql(app, refuseNewRows("QRTZ_SIMPLE_TRIGGERS"));

            assertThatThrownBy(() -> alarms.update(userId, id, oneOff(due.plusDays(2))))
                .isInstanceOf(RuntimeException.class);

            assertThat(app.getBean(AlarmRepository.class).findById(id).orElseThrow().getDate())
                .isEqualTo(due.toLocalDate());
            assertThat(trigger(app, id).getStartTime()).isEqualTo(before);
        }
    }

    @Test
    void aRowThatFailsAsItIsCommittedTakesTheTriggerWithIt() throws Exception {
        try (ConfigurableApplicationContext app = start(fresh())) {
            AlarmService alarms = app.getBean(AlarmService.class);
            long userId = user(app);
            // The days are written as the transaction commits, after the schedule has been.
            sql(app, refuseNewRows("alarm_days"));

            assertThatThrownBy(() -> alarms.create(userId, daily(LocalTime.NOON))).isInstanceOf(RuntimeException.class);

            assertThat(app.getBean(AlarmRepository.class).count()).isZero();
            assertThat(app.getBean(AlarmSchedule.class).alarmIds()).isEmpty();
        }
    }

    @Test
    void aTriggerThatCannotBeWrittenTakesTheRowWithIt() throws Exception {
        try (ConfigurableApplicationContext app = start(fresh())) {
            AlarmService alarms = app.getBean(AlarmService.class);
            long userId = user(app);
            sql(app, refuseNewRows("QRTZ_CRON_TRIGGERS"));

            assertThatThrownBy(() -> alarms.create(userId, daily(LocalTime.NOON)))
                .isInstanceOf(ScheduleException.class);

            assertThat(app.getBean(AlarmRepository.class).count()).isZero();
            assertThat(app.getBean(AlarmSchedule.class).alarmIds()).isEmpty();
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
            second.getBean(AlarmSchedule.class).snooze(id, userId, lastDue.plusSeconds(1),
                Instant.now());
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
            CountDownLatch ran = executions(second.getBean(Scheduler.class), 1);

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
            awaitNoneUnderWay(second);

            assertThat(second.getBean(FakeEngine.class).firings).isEmpty();
        }
    }

    /** Recovery is set up as Quartz starts, so once nothing is fired or waiting to recover, it has all run. */
    private static void awaitNoneUnderWay(ConfigurableApplicationContext app) throws SQLException {
        String underWay = "SELECT (SELECT COUNT(*) FROM QRTZ_FIRED_TRIGGERS) + "
            + "(SELECT COUNT(*) FROM QRTZ_TRIGGERS WHERE TRIGGER_GROUP = 'RECOVERING_JOBS')";
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        try (Connection connection = app.getBean(DataSource.class).getConnection();
                PreparedStatement count = connection.prepareStatement(underWay)) {
            while (count(count) > 0) {
                assertThat(System.nanoTime()).isLessThan(until);
                Thread.onSpinWait();
            }
        }
    }

    private static int count(PreparedStatement count) throws SQLException {
        try (ResultSet result = count.executeQuery()) {
            result.next();
            return result.getInt(1);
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
