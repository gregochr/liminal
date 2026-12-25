package org.gregochr.liminal;

import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.repository.AlarmRepository;
import org.gregochr.liminal.service.alarm.AlarmJob;
import org.gregochr.liminal.service.alarm.AlarmSchedule;
import org.gregochr.liminal.service.alarm.AlarmService;
import org.gregochr.liminal.service.alarm.ScheduleCheck;
import org.gregochr.liminal.service.alarm.ScheduleException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.quartz.JobBuilder;
import org.quartz.Scheduler;
import org.quartz.SchedulerException;
import org.quartz.Trigger;
import org.quartz.TriggerBuilder;
import org.quartz.TriggerKey;
import org.springframework.context.ConfigurableApplicationContext;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Date;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * What a schedule that is changed or broken, or a write that fails, does to the alarms. Run, with the contract it adds
 * to, on H2 and on the PostgreSQL that compose uses.
 */
abstract class SchedulingBreakageContract extends SchedulingStoreContract {

    /** The statement that makes the database refuse any new row in a table. */
    abstract String refuseNewRows(String table);

    /** Has Quartz take an alarm's or a snooze's one-off trigger for a repeating one, so that it cannot be read. */
    private static void makeUnreadable(ConfigurableApplicationContext app, String trigger) {
        SchedulingProbe.sql(app, "UPDATE QRTZ_TRIGGERS SET TRIGGER_TYPE = 'CRON' WHERE TRIGGER_NAME = ?", trigger);
    }

    /** Both alarms, fallen due, are rung: one unreadable trigger would keep either from being. */
    private static void bothRing(ConfigurableApplicationContext app, long first, long second) throws Exception {
        Scheduler quartz = app.getBean(Scheduler.class);
        quartz.standby();
        SchedulingProbe.sql(app, "UPDATE QRTZ_TRIGGERS SET NEXT_FIRE_TIME = ? WHERE TRIGGER_NAME IN (?, ?)",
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
            SchedulingProbe.sql(app, refuseNewRows("QRTZ_CRON_TRIGGERS"));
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
            SchedulingProbe.sql(app, refuseNewRows("QRTZ_SIMPLE_TRIGGERS"));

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
            SchedulingProbe.sql(app, refuseNewRows("alarm_days"));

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
            SchedulingProbe.sql(app, refuseNewRows("QRTZ_CRON_TRIGGERS"));

            assertThatThrownBy(() -> alarms.create(userId, daily(LocalTime.NOON)))
                .isInstanceOf(ScheduleException.class);

            assertThat(app.getBean(AlarmRepository.class).count()).isZero();
            assertThat(app.getBean(AlarmSchedule.class).alarmIds()).isEmpty();
        }
    }
}
