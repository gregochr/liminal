package org.gregochr.liminal.scheduler;

import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.model.AlarmType;
import org.gregochr.liminal.model.Role;
import org.gregochr.liminal.model.User;
import org.gregochr.liminal.repository.AlarmRepository;
import org.gregochr.liminal.repository.UserRepository;
import org.gregochr.liminal.service.AlarmJob;
import org.gregochr.liminal.service.AlarmReconciler;
import org.junit.jupiter.api.Test;
import org.quartz.CronScheduleBuilder;
import org.quartz.CronTrigger;
import org.quartz.JobBuilder;
import org.quartz.JobKey;
import org.quartz.Scheduler;
import org.quartz.SchedulerException;
import org.quartz.Trigger;
import org.quartz.TriggerBuilder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.Date;
import java.util.List;
import java.util.TimeZone;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The repo's first integration test, and it exists because the property it covers cannot be
 * observed any other way.
 *
 * <p>{@code org.quartz.Scheduler} is {@code @Mock}ed throughout the unit suite, so the switch
 * from the in-memory RAMJobStore to a JDBC job store is invisible to every one of those tests
 * — they stay green whether alarms persist or not. That is precisely the defect being fixed
 * here: a restart used to cancel every alarm silently while the UI still listed them as
 * enabled.
 *
 * <p>These tests therefore drive a real Quartz scheduler against a real database and assert
 * on what is actually stored.
 */
@SpringBootTest
@ActiveProfiles("test")
class AlarmPersistenceIT {

    @Autowired private Scheduler scheduler;
    @Autowired private AlarmRepository alarmRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private AlarmReconciler reconciler;

    @Test
    void quartzUsesAPersistentJobStore() throws SchedulerException {
        // The whole fix rests on this. RAMJobStore reports itself as not supporting
        // persistence, so this fails loudly if the config regresses.
        assertThat(scheduler.getMetaData().isJobStoreSupportsPersistence())
                .as("Quartz must use a persistent job store, or alarms die on restart")
                .isTrue();
    }

    @Test
    void schemaIsCreatedWithoutWipingExistingJobs() throws SchedulerException {
        // Guards the other half of the trap: Quartz's stock DDL drops all 11 tables, so
        // running it on every boot would silently discard persisted triggers. Ours is
        // idempotent. If a scheduled job survives being visible here, the schema step did
        // not truncate it.
        Alarm alarm = persistAlarm(LocalTime.of(7, 30));
        reconciler.reconcileAlarms(0);

        assertThat(scheduler.checkExists(JobKey.jobKey("alarm-" + alarm.getId(), "alarms")))
                .as("trigger should exist after reconcile")
                .isTrue();

        // Re-running reconcile is what a restart does. It must not lose or duplicate.
        reconciler.reconcileAlarms(0);

        assertThat(scheduler.checkExists(JobKey.jobKey("alarm-" + alarm.getId(), "alarms"))).isTrue();
        assertThat(scheduler.getTriggersOfJob(JobKey.jobKey("alarm-" + alarm.getId(), "alarms")))
                .as("reconcile must be idempotent, not additive")
                .hasSize(1);
    }

    @Test
    void reconcileRegistersEveryEnabledAlarmAndSkipsDisabledOnes() throws SchedulerException {
        Alarm enabled = persistAlarm(LocalTime.of(6, 15));
        Alarm disabled = persistAlarm(LocalTime.of(8, 45));
        disabled.setEnabled(false);
        alarmRepository.save(disabled);

        reconciler.reconcileAlarms(0);

        assertThat(scheduler.checkExists(JobKey.jobKey("alarm-" + enabled.getId(), "alarms"))).isTrue();
        assertThat(scheduler.checkExists(JobKey.jobKey("alarm-" + disabled.getId(), "alarms")))
                .as("a disabled alarm must not be scheduled by reconcile")
                .isFalse();
    }

    @Test
    void aMissedRecurringAlarmDoesNotFireLateOnRestart() throws SchedulerException {
        // The misfire hazard the JDBC store introduces. Quartz's default (SMART_POLICY ->
        // FIRE_ONCE_NOW) would fire a 07:00 alarm the moment the app came back at 09:00.
        Alarm alarm = persistAlarm(LocalTime.of(7, 0));
        reconciler.reconcileAlarms(0);

        List<? extends Trigger> triggers =
                scheduler.getTriggersOfJob(JobKey.jobKey("alarm-" + alarm.getId(), "alarms"));

        assertThat(triggers).hasSize(1);
        assertThat(triggers.get(0).getMisfireInstruction())
                .as("cron alarms must skip a missed firing, never fire it late")
                .isEqualTo(CronTrigger.MISFIRE_INSTRUCTION_DO_NOTHING);

        // And the next firing must be in the future, not now.
        assertThat(triggers.get(0).getNextFireTime()).isAfter(new Date());
    }

    @Test
    void reconcileReplacesAStaleUtcTriggerWithOneInTheAlarmZone() throws SchedulerException {
        // The trap behind the timezone fix. Triggers now persist, so every deployed database
        // holds triggers built in UTC before the fix. If reconcile skipped alarms whose
        // trigger already exists, the fix would work for new alarms and do nothing for the
        // ones that matter. Reproduce a pre-fix database: a trigger built in UTC.
        Alarm alarm = persistAlarm(LocalTime.of(7, 0), List.of(DayOfWeek.WEDNESDAY));
        JobKey jobKey = JobKey.jobKey("alarm-" + alarm.getId(), "alarms");
        scheduler.scheduleJob(
                JobBuilder.newJob(AlarmJob.class).withIdentity(jobKey)
                        .usingJobData(AlarmJob.ALARM_ID_KEY, alarm.getId()).storeDurably().build(),
                TriggerBuilder.newTrigger().withIdentity("trigger-" + alarm.getId(), "alarms")
                        .withSchedule(CronScheduleBuilder.cronSchedule("0 0 7 ? * WED")
                                .withMisfireHandlingInstructionDoNothing()
                                .inTimeZone(TimeZone.getTimeZone("UTC")))
                        .build());
        // A July Wednesday in the future: a stored trigger reports no fire times before it
        // was created, and July is the half of the year where UTC and London disagree.
        LocalDate julyWednesday = LocalDate.now().plusYears(1).withMonth(7).withDayOfMonth(1)
                .with(TemporalAdjusters.nextOrSame(DayOfWeek.WEDNESDAY));
        Instant midnightUtc = julyWednesday.atStartOfDay(ZoneOffset.UTC).toInstant();
        Instant sevenUtc = midnightUtc.plus(7, ChronoUnit.HOURS);
        Instant sevenBst = midnightUtc.plus(6, ChronoUnit.HOURS);
        assertThat(onlyTriggerOf(jobKey).getFireTimeAfter(Date.from(midnightUtc)).toInstant())
                .as("precondition: the stale trigger really is in UTC")
                .isEqualTo(sevenUtc);

        // The JVM default zone is pinned to UTC by failsafe (-Duser.timezone=UTC), matching the
        // production container. Changing it inside the test would also corrupt the
        // LocalTime round-trip through the database.
        assertThat(TimeZone.getDefault().getID()).isEqualTo("UTC");
        reconciler.reconcileAlarms(0);

        Trigger rebuilt = onlyTriggerOf(jobKey);
        assertThat(rebuilt.getFireTimeAfter(Date.from(midnightUtc)).toInstant())
                .as("07:00 alarm must fire at 07:00 BST (06:00Z), not 07:00Z")
                .isEqualTo(sevenBst);
        assertThat(rebuilt.getMisfireInstruction())
                .as("rebuilding must not weaken the never-fire-late policy")
                .isEqualTo(CronTrigger.MISFIRE_INSTRUCTION_DO_NOTHING);
    }

    @Test
    void reconcileLeavesAPendingSnoozeUntouched() throws SchedulerException {
        // Rebuilding alarm triggers must not collaterally destroy a snooze that is still
        // counting down. Snoozes live in their own job group and are only removed if expired.
        Alarm alarm = persistAlarm(LocalTime.of(7, 0), List.of(DayOfWeek.WEDNESDAY));
        JobKey snoozeKey = JobKey.jobKey("snooze-" + alarm.getId(), "snooze");
        Date restartAt = Date.from(Instant.now().plusSeconds(9 * 60));
        scheduler.scheduleJob(
                JobBuilder.newJob(AlarmJob.class).withIdentity(snoozeKey)
                        .usingJobData(AlarmJob.ALARM_ID_KEY, alarm.getId()).build(),
                TriggerBuilder.newTrigger().withIdentity("snooze-trigger-" + alarm.getId(), "snooze")
                        .startAt(restartAt).build());
        try {
            reconciler.reconcileOnStartup();

            assertThat(scheduler.checkExists(snoozeKey))
                    .as("a snooze due in nine minutes must survive reconcile")
                    .isTrue();
            assertThat(onlyTriggerOf(snoozeKey).getNextFireTime()).isEqualTo(restartAt);
            assertThat(scheduler.checkExists(JobKey.jobKey("alarm-" + alarm.getId(), "alarms")))
                    .as("while the alarm itself is still rebuilt")
                    .isTrue();
        } finally {
            scheduler.deleteJob(snoozeKey);
        }
    }

    private Trigger onlyTriggerOf(JobKey key) throws SchedulerException {
        List<? extends Trigger> triggers = scheduler.getTriggersOfJob(key);
        assertThat(triggers).hasSize(1);
        return triggers.get(0);
    }

    private Alarm persistAlarm(LocalTime wakeTime) {
        return persistAlarm(wakeTime, List.of(DayOfWeek.MONDAY, DayOfWeek.TUESDAY));
    }

    private Alarm persistAlarm(LocalTime wakeTime, List<DayOfWeek> days) {
        User user = userRepository.save(User.builder()
                .username("recon-" + System.nanoTime())
                .displayName("Reconcile Test")
                .passwordHash("x")
                .role(Role.USER)
                .build());

        return alarmRepository.save(Alarm.builder()
                .user(user)
                .alarmType(AlarmType.RECURRING)
                .days(days)
                .wakeTime(wakeTime)
                .startVolume(10)
                .targetVolume(60)
                .rampDurationMinutes(20)
                .enabled(true)
                .build());
    }
}
