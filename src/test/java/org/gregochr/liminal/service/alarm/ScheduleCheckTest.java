package org.gregochr.liminal.service.alarm;

import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.model.AlarmType;
import org.gregochr.liminal.model.User;
import org.gregochr.liminal.repository.AlarmRepository;
import org.gregochr.liminal.support.MutableClock;
import org.gregochr.liminal.support.RamQuartz;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.quartz.JobDetail;
import org.quartz.JobKey;
import org.quartz.Scheduler;
import org.quartz.SchedulerException;
import org.quartz.Trigger;
import org.quartz.TriggerKey;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;
import java.util.Date;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(OutputCaptureExtension.class)
class ScheduleCheckTest {

    private static final java.time.LocalDate DISABLED_ON = java.time.LocalDate.of(2020, 1, 1);
    private static final LocalTime DISABLED_AT = LocalTime.of(7, 0);
    private final AlarmRepository alarms = mock(AlarmRepository.class);
    private final FiringLedger ledger = new FiringLedger();
    private final java.util.List<Long> told = new java.util.ArrayList<>();
    private Scheduler quartz;
    private AlarmSchedule schedule;
    private ScheduleCheck check;

    @BeforeEach
    void setUp() {
        quartz = RamQuartz.create();
        PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
        AlarmTimes times = AlarmTimesTest.times("UTC");
        schedule = new AlarmSchedule(quartz, times, manager);
        check = new ScheduleCheck(alarms, schedule, new AlarmLocks(), ledger,
            new OneOffs(alarms, times, ledger, manager, TestBounds.generous()), new MutableClock(),
            TestBounds.generous(), told::add);
    }

    @AfterEach
    void tidy() throws SchedulerException {
        quartz.shutdown();
    }

    private static Alarm alarm(long id, boolean enabled) {
        return Alarm.builder().id(id).user(User.builder().id(4L).build()).alarmType(AlarmType.RECURRING)
            .days(List.of(DayOfWeek.values())).wakeTime(LocalTime.of(7, 0)).enabled(enabled).build();
    }

    private void stored(Alarm... stored) {
        when(alarms.findEnabledWithDays())
            .thenReturn(java.util.Arrays.stream(stored).filter(Alarm::getEnabled).toList());
        for (Alarm alarm : stored) {
            when(alarms.findById(alarm.getId())).thenReturn(Optional.of(alarm));
        }
    }

    private Trigger trigger(long id) throws SchedulerException {
        return quartz.getTrigger(TriggerKey.triggerKey("trigger-" + id, "alarms"));
    }

    /** Puts the trigger back to a start in the past, as though its firing were missed. */
    private Date missed(long id) throws SchedulerException {
        Date past = Date.from(Instant.parse("2020-01-01T07:00:00Z"));
        JobDetail job = quartz.getJobDetail(JobKey.jobKey("alarm-" + id, "alarms"));
        Trigger old = trigger(id);
        quartz.scheduleJob(job, java.util.Set.of(old.getTriggerBuilder().startAt(past).build()), true);
        return trigger(id).getNextFireTime();
    }

    @Test
    void anEnabledAlarmWithNoScheduleGetsOne() throws SchedulerException {
        stored(alarm(1, true));

        check.run();

        assertThat(trigger(1)).isNotNull();
        JobDetail job = quartz.getJobDetail(JobKey.jobKey("alarm-1", "alarms"));
        assertThat(job.requestsRecovery()).isTrue();
        assertThat(job.getJobDataMap().getLong("userId")).isEqualTo(4L);
        assertThat(trigger(1).getMisfireInstruction()).isEqualTo(Trigger.MISFIRE_INSTRUCTION_IGNORE_MISFIRE_POLICY);
    }

    @Test
    void aScheduleThatIsRightIsNotTouchedSoAMissedFiringSurvives() throws SchedulerException {
        stored(alarm(1, true));
        check.run();
        Date due = missed(1);

        check.run();

        assertThat(trigger(1).getNextFireTime()).isEqualTo(due);
        assertThat(due).isBefore(new Date());
    }

    @Test
    void aScheduleBuiltFromSomethingElseOrWithoutItsTriggerIsRebuilt() throws SchedulerException {
        Alarm alarm = alarm(1, true);
        stored(alarm);
        check.run();
        missed(1);
        alarm.setWakeTime(LocalTime.of(8, 0));

        check.run();
        assertThat(trigger(1).getNextFireTime()).isAfter(new Date());

        quartz.unscheduleJob(TriggerKey.triggerKey("trigger-1", "alarms"));
        check.run();
        assertThat(trigger(1)).isNotNull();
    }

    @Test
    void jobsWithoutAnEnabledAlarmGoButASnoozeStaysWhileItsAlarmExists() throws SchedulerException {
        Instant later = Instant.parse("2040-01-01T00:00:00Z");
        stored(alarm(1, true), alarm(2, true));
        check.run();
        schedule.snooze(2, 4, later, later.minusSeconds(540));
        schedule.snooze(3, 4, later, later.minusSeconds(540));
        stored(alarm(1, false), alarm(2, false));
        when(alarms.findById(3L)).thenReturn(Optional.empty());

        check.run();

        assertThat(trigger(1)).isNull();
        assertThat(trigger(2)).isNull();
        assertThat(schedule.snoozedUntil(2)).contains(later);
        assertThat(schedule.snoozedUntil(3)).isEmpty();
        assertThat(schedule.alarmIds()).containsExactly(2L);
    }

    @Test
    void aSnoozeWithNoTriggerIsRemoved() throws SchedulerException {
        stored(alarm(1, false));
        Instant far = Instant.parse("2040-01-01T00:00:00Z");
        schedule.snooze(1, 4, far, far.minusSeconds(540));
        JobDetail job = quartz.getJobDetail(JobKey.jobKey("snooze-1", "snooze"));
        quartz.deleteJob(job.getKey());
        quartz.addJob(job, true, true);

        check.run();

        assertThat(quartz.checkExists(job.getKey())).isFalse();
    }

    @Test
    void anAlarmBeingGotGoingIsLeftAlone() throws SchedulerException {
        stored(alarm(1, true));
        ledger.began(4, 1);

        check.run();
        assertThat(trigger(1)).isNull();
        ledger.ended(4, 1);
        check.run();

        assertThat(trigger(1)).isNotNull();
    }

    @Test
    void aOneOffThatHasRungButCouldNotBeSwitchedOffIsSwitchedOffNotRungAgain() throws SchedulerException {
        Alarm once = alarm(1, true);
        once.setAlarmType(AlarmType.ONE_OFF);
        once.setDate(java.time.LocalDate.of(2020, 1, 1));
        stored(once);
        ledger.owe(1, Instant.parse("2020-01-01T07:00:00Z"));
        when(alarms.disableIfOfType(1L, AlarmType.ONE_OFF, DISABLED_ON, DISABLED_AT))
            .thenThrow(new IllegalStateException())
            .thenAnswer(call -> {
                once.setEnabled(false);
                return 1;
            });

        check.run();
        // Still on, so there is nothing new to show.
        assertThat(told).isEmpty();
        assertThat(trigger(1)).isNull();
        assertThat(ledger.owed(1)).isPresent();
        check.run();

        assertThat(ledger.owed(1)).isEmpty();
        assertThat(trigger(1)).isNull();
        assertThat(told).containsExactly(once.getUser().getId());
    }

    @Test
    void anAlarmThatGoesOnFailingIsLoggedOnce(CapturedOutput output) {
        Alarm broken = alarm(1, true);
        broken.setWakeTime(null);
        stored(broken);

        assertThatThrownBy(() -> check.run()).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> check.run()).isInstanceOf(IllegalStateException.class);

        assertThat(output.getAll().split("schedule could not be checked — alarmId=1", -1)).hasSize(2);
    }

    @Test
    void leftoversThatCannotBeLookedAtDoNotKeepTheAlarmsFromBeingChecked() {
        AlarmSchedule failing = mock(AlarmSchedule.class);
        doThrow(new ScheduleException(new SchedulerException("x"))).when(failing).clearUnreadableLeftovers();
        when(failing.alarmIds()).thenReturn(java.util.Set.of(3L));
        when(alarms.findById(3L)).thenReturn(Optional.empty());

        new ScheduleCheck(alarms, failing, new AlarmLocks(), ledger,
            mock(OneOffs.class), new MutableClock(), TestBounds.generous(), userId -> { }).run();

        verify(failing).cancelSnooze(3L);
    }

    @Test
    void oneAlarmThatFailsDoesNotKeepTheOthersFromBeingChecked() throws SchedulerException {
        Alarm broken = alarm(1, true);
        broken.setWakeTime(null);
        stored(broken, alarm(2, true));

        assertThatThrownBy(() -> check.run()).isInstanceOf(IllegalStateException.class).hasMessageContaining("1 ");

        assertThat(trigger(2)).isNotNull();
    }

    @Test
    void everyCheckClearsTheLeftoversThatCouldStopAllFiring() {
        AlarmSchedule watched = mock(AlarmSchedule.class);
        AlarmTimes times = AlarmTimesTest.times("UTC");

        new ScheduleCheck(alarms, watched, new AlarmLocks(), ledger,
            new OneOffs(alarms, times, ledger, mock(PlatformTransactionManager.class), TestBounds.generous()),
            new MutableClock(), TestBounds.generous(), userId -> { }).run();

        org.mockito.Mockito.verify(watched).clearUnreadableLeftovers();
    }

    @Test
    void aOneOffSetForLaterIsScheduledInTheSameCheckThatPaysAnOldFiring() throws SchedulerException {
        Alarm later = alarm(1, true);
        later.setAlarmType(AlarmType.ONE_OFF);
        later.setDate(java.time.LocalDate.of(2030, 1, 1));
        stored(later);
        ledger.owe(1, Instant.parse("2020-01-01T07:00:00Z"));

        check.run();

        assertThat(ledger.owed(1)).isEmpty();
        assertThat(trigger(1)).isNotNull();
    }
}
