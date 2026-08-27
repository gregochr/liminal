package org.gregochr.liminal.scheduler;

import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.model.AlarmType;
import org.gregochr.liminal.model.Role;
import org.gregochr.liminal.model.User;
import org.gregochr.liminal.repository.AlarmRepository;
import org.gregochr.liminal.repository.UserRepository;
import org.gregochr.liminal.service.AlarmReconciler;
import org.junit.jupiter.api.Test;
import org.quartz.CronTrigger;
import org.quartz.JobKey;
import org.quartz.Scheduler;
import org.quartz.SchedulerException;
import org.quartz.Trigger;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.time.DayOfWeek;
import java.time.LocalTime;
import java.util.Date;
import java.util.List;

import static org.assertj.core.api.Assertions.*;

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

    private Alarm persistAlarm(LocalTime wakeTime) {
        User user = userRepository.save(User.builder()
                .username("recon-" + System.nanoTime())
                .displayName("Reconcile Test")
                .passwordHash("x")
                .role(Role.USER)
                .build());

        return alarmRepository.save(Alarm.builder()
                .user(user)
                .alarmType(AlarmType.RECURRING)
                .days(List.of(DayOfWeek.MONDAY, DayOfWeek.TUESDAY))
                .wakeTime(wakeTime)
                .startVolume(10)
                .targetVolume(60)
                .rampDurationMinutes(20)
                .enabled(true)
                .build());
    }
}
