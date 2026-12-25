package org.gregochr.liminal.service.alarm;

import org.quartz.impl.matchers.GroupMatcher;
import org.mockito.InOrder;
import static org.mockito.Mockito.inOrder;
import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.model.AlarmType;
import org.gregochr.liminal.model.User;
import org.gregochr.liminal.support.RamQuartz;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.quartz.CronScheduleBuilder;
import org.quartz.JobDetail;
import org.quartz.JobKey;
import org.quartz.Scheduler;
import org.quartz.SchedulerException;
import org.quartz.SimpleScheduleBuilder;
import org.quartz.Trigger;
import org.quartz.TriggerBuilder;
import org.quartz.TriggerKey;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;
import java.util.Date;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** What cannot be provoked in a real scheduler: triggers in error, and a scheduler that fails. */
class AlarmScheduleTest {

    private final Scheduler quartz = mock(Scheduler.class);
    private final AlarmTimes times = AlarmTimesTest.times("UTC");
    private final AlarmSchedule schedule = new AlarmSchedule(quartz, times,
        mock(org.springframework.transaction.PlatformTransactionManager.class));

    private static Alarm alarm() {
        return Alarm.builder().id(1L).user(User.builder().id(4L).build()).alarmType(AlarmType.RECURRING)
            .days(List.of(DayOfWeek.MONDAY)).wakeTime(LocalTime.of(7, 0)).enabled(true).build();
    }

    @Test
    void aTriggerInErrorIsRebuiltFromTheTimeItWasDue() throws SchedulerException {
        Alarm alarm = alarm();
        JobDetail job = Jobs.job(Jobs.alarmJob(1), 1, 4, false, times.fingerprint(alarm));
        Date due = new Date(0);
        org.quartz.spi.OperableTrigger trigger = (org.quartz.spi.OperableTrigger) TriggerBuilder.newTrigger()
            .withIdentity(Jobs.alarmTrigger(1)).startAt(due)
            .withSchedule(CronScheduleBuilder.dailyAtHourAndMinute(7, 0)).build();
        trigger.setNextFireTime(due);
        when(quartz.getJobDetail(Jobs.alarmJob(1))).thenReturn(job);
        when(quartz.getTrigger(Jobs.alarmTrigger(1))).thenReturn(trigger);
        when(quartz.getTriggerState(Jobs.alarmTrigger(1))).thenReturn(Trigger.TriggerState.ERROR);

        schedule.repair(alarm);

        org.mockito.ArgumentCaptor<Set<Trigger>> triggers = captor();
        org.mockito.ArgumentCaptor<JobDetail> jobs = org.mockito.ArgumentCaptor.forClass(JobDetail.class);
        verify(quartz).scheduleJob(jobs.capture(), triggers.capture(), ArgumentMatchers.eq(true));
        assertThat(triggers.getValue()).extracting(Trigger::getStartTime).containsExactly(due);
    }

    @Test
    void savingAnAlarmAgainLeavesAFiringThatIsDueToBeTaken() throws SchedulerException {
        Scheduler real = RamQuartz.create();
        try {
            AlarmSchedule kept = new AlarmSchedule(real, times,
                mock(org.springframework.transaction.PlatformTransactionManager.class));
            Alarm alarm = alarm();
            kept.set(alarm);
            Date due = new Date(0);
            org.quartz.spi.OperableTrigger overdue = (org.quartz.spi.OperableTrigger) real
                .getTrigger(Jobs.alarmTrigger(1));
            overdue.setNextFireTime(due);
            overdue.setStartTime(due);
            real.rescheduleJob(Jobs.alarmTrigger(1), overdue);
            Date before = real.getTrigger(Jobs.alarmTrigger(1)).getNextFireTime();

            alarm.setStartVolume(3);
            kept.set(alarm);

            assertThat(real.getTrigger(Jobs.alarmTrigger(1)).getNextFireTime()).isEqualTo(before);
            alarm.setWakeTime(LocalTime.of(8, 0));
            kept.set(alarm);
            assertThat(real.getTrigger(Jobs.alarmTrigger(1)).getNextFireTime()).isAfter(before);
        } finally {
            real.shutdown();
        }
    }

    @SuppressWarnings("unchecked")
    private static org.mockito.ArgumentCaptor<Set<Trigger>> captor() {
        return org.mockito.ArgumentCaptor.forClass(Set.class);
    }

    @Test
    void aSnoozeTriggerInErrorIsRebuiltWithTheSameTime() throws SchedulerException {
        JobDetail job = Jobs.job(Jobs.snoozeJob(1), 1, 4, true, "");
        Date due = new Date(60_000);
        Trigger trigger = TriggerBuilder.newTrigger().withIdentity(Jobs.snoozeTrigger(1)).startAt(due)
            .withSchedule(SimpleScheduleBuilder.simpleSchedule()).build();
        when(quartz.getJobDetail(Jobs.snoozeJob(1))).thenReturn(job);
        when(quartz.getTrigger(Jobs.snoozeTrigger(1))).thenReturn(trigger);
        when(quartz.getTriggerState(Jobs.snoozeTrigger(1))).thenReturn(Trigger.TriggerState.ERROR);

        schedule.repairSnooze(alarm(), Instant.EPOCH);

        org.mockito.ArgumentCaptor<Set<Trigger>> triggers = captor();
        verify(quartz).scheduleJob(ArgumentMatchers.eq(job), triggers.capture(), ArgumentMatchers.eq(true));
        assertThat(triggers.getValue()).extracting(Trigger::getStartTime).containsExactly(due);
    }

    @Test
    void aSnoozeWhoseTimeHasComeIsNoLongerWaiting() throws SchedulerException {
        Trigger trigger = TriggerBuilder.newTrigger().withIdentity(Jobs.snoozeTrigger(1)).build();
        when(quartz.getTrigger(Jobs.snoozeTrigger(1))).thenReturn(trigger);
        when(quartz.getTriggerState(Jobs.snoozeTrigger(1))).thenReturn(Trigger.TriggerState.COMPLETE);

        assertThat(schedule.snoozedUntil(1)).isEmpty();
    }

    @Test
    void aScheduleThatChangesAsItIsRemovedIsRemovedAtTheSecondTry() throws SchedulerException {
        when(quartz.unscheduleJob(Jobs.snoozeTrigger(1))).thenThrow(new SchedulerException("gone")).thenReturn(false);

        schedule.cancelSnooze(1);

        verify(quartz).deleteJob(Jobs.snoozeJob(1));
    }

    @Test
    void aTriggerThatCannotEvenBeLookedForIsNotTakenToBeUnreadable() throws SchedulerException {
        when(quartz.getTrigger(Jobs.alarmTrigger(1))).thenThrow(new SchedulerException("down"));

        assertThatThrownBy(() -> schedule.repair(alarm())).isInstanceOf(ScheduleException.class);

        verify(quartz, never()).unscheduleJob(Jobs.alarmTrigger(1));
    }

    @Test
    void aSnoozeThatCannotBeLookedUpRings() throws SchedulerException {
        when(quartz.getJobDetail(Jobs.snoozeJob(1))).thenThrow(new SchedulerException("down"));

        assertThat(schedule.snoozeStands(1, "mark")).isTrue();
    }

    @Test
    void aFailureOfTheSchedulerIsNeverSwallowed() throws SchedulerException {
        TriggerKey key = Jobs.snoozeTrigger(1);
        JobKey job = Jobs.snoozeJob(1);
        when(quartz.getTrigger(key)).thenThrow(new SchedulerException("down"));
        when(quartz.deleteJob(job)).thenThrow(new SchedulerException("down"));

        assertThatThrownBy(() -> schedule.snoozedUntil(1)).isInstanceOf(ScheduleException.class);
        assertThatThrownBy(() -> schedule.cancelSnooze(1)).isInstanceOf(ScheduleException.class)
            .hasCauseInstanceOf(SchedulerException.class);
        assertThat(Jobs.alarmId(job)).isEqualTo(1);
    }

    @Test
    void aOneOffAndASnoozeKeepTheTimeTheyWereDueWhenMissed() throws SchedulerException {
        Scheduler real = RamQuartz.create();
        try {
            AlarmSchedule kept = new AlarmSchedule(real, times,
                mock(org.springframework.transaction.PlatformTransactionManager.class));
            Alarm once = alarm();
            once.setAlarmType(AlarmType.ONE_OFF);
            once.setDate(java.time.LocalDate.of(2030, 1, 1));
            kept.set(once);
            kept.snooze(1, 4, java.time.Instant.parse("2030-01-01T07:09:00Z"),
                java.time.Instant.parse("2030-01-01T07:00:00Z"));

            for (org.quartz.TriggerKey key : List.of(Jobs.alarmTrigger(1), Jobs.snoozeTrigger(1))) {
                assertThat(real.getTrigger(key).getMisfireInstruction())
                    .isEqualTo(Trigger.MISFIRE_INSTRUCTION_IGNORE_MISFIRE_POLICY);
            }
        } finally {
            real.shutdown();
        }
    }

    /** A trigger that is there but cannot be read. */
    private void unreadable(org.quartz.TriggerKey key) throws SchedulerException {
        when(quartz.getTrigger(key)).thenThrow(new SchedulerException("unreadable"));
        when(quartz.checkExists(key)).thenReturn(true);
    }

    @Test
    void anAlarmsUnreadableTriggerIsReplacedByOneThatCanRing() throws SchedulerException {
        unreadable(Jobs.alarmTrigger(1));

        schedule.repair(alarm());

        org.mockito.ArgumentCaptor<Set<Trigger>> triggers = captor();
        org.mockito.ArgumentCaptor<JobDetail> jobs = org.mockito.ArgumentCaptor.forClass(JobDetail.class);
        InOrder order = inOrder(quartz);
        order.verify(quartz).unscheduleJob(Jobs.alarmTrigger(1));
        verify(quartz).unscheduleJob(Jobs.alarmTrigger(1));
        order.verify(quartz).scheduleJob(jobs.capture(), triggers.capture(), ArgumentMatchers.eq(true));
        assertThat(triggers.getValue()).extracting(Trigger::getKey).containsExactly(Jobs.alarmTrigger(1));
    }

    @Test
    void aSnoozeWhoseTriggerCannotBeReadRingsAtOnceAndIsNotThrownAway() throws SchedulerException {
        when(quartz.getJobDetail(Jobs.snoozeJob(1))).thenReturn(Jobs.job(Jobs.snoozeJob(1), 1, 4, true, ""));
        unreadable(Jobs.snoozeTrigger(1));
        java.time.Instant now = java.time.Instant.parse("2026-03-02T07:00:00Z");

        schedule.repairSnooze(alarm(), now);

        org.mockito.ArgumentCaptor<Set<Trigger>> triggers = captor();
        org.mockito.ArgumentCaptor<JobDetail> jobs = org.mockito.ArgumentCaptor.forClass(JobDetail.class);
        verify(quartz).scheduleJob(jobs.capture(), triggers.capture(), ArgumentMatchers.eq(true));
        assertThat(triggers.getValue()).extracting(Trigger::getStartTime).containsExactly(Date.from(now));
        verify(quartz, never()).deleteJob(Jobs.snoozeJob(1));
    }

    @Test
    void anUnreadableTriggerThatIsNobodysIsRemovedAndNoOtherIsRead() throws SchedulerException {
        org.quartz.TriggerKey recovering = org.quartz.TriggerKey.triggerKey("recover_1", "RECOVERING_JOBS");
        when(quartz.getTriggerGroupNames()).thenReturn(List.of(Jobs.ALARMS, Jobs.SNOOZES, "RECOVERING_JOBS"));
        when(quartz.getTriggerKeys(GroupMatcher.triggerGroupEquals("RECOVERING_JOBS")))
            .thenReturn(Set.of(recovering));
        unreadable(recovering);

        schedule.clearUnreadableLeftovers();

        verify(quartz).unscheduleJob(recovering);
        @SuppressWarnings("unchecked")
        org.mockito.ArgumentCaptor<GroupMatcher<org.quartz.TriggerKey>> asked =
            org.mockito.ArgumentCaptor.forClass(GroupMatcher.class);
        verify(quartz).getTriggerKeys(asked.capture());
        assertThat(asked.getValue().getCompareToValue()).isEqualTo("RECOVERING_JOBS");
    }

    @Test
    void onlyThatUsersSnoozeSetByThenIsRemovedAndItSaysWhetherThereWasOne() {
        Scheduler real = RamQuartz.create();
        try {
            AlarmSchedule kept = new AlarmSchedule(real, times,
                mock(org.springframework.transaction.PlatformTransactionManager.class));
            Instant at = Instant.parse("2026-03-02T07:09:00Z");
            Instant set = at.minusSeconds(60);
            assertThat(kept.cancelSnoozeSetBy(1, 4, set)).isFalse();
            kept.snooze(1, 4, at, set);

            assertThat(kept.cancelSnoozeSetBy(1, 5, set)).isFalse();
            assertThat(kept.cancelSnoozeSetBy(1, 4, set.minusMillis(1))).isFalse();
            assertThat(kept.cancelSnoozeSetBy(1, 4, set)).isTrue();
            assertThat(kept.snoozedUntil(1)).isEmpty();
        } finally {
            shutDown(real);
        }
    }

    @Test
    void aSnoozeThatDoesNotSayWhenItWasSetIsTakenFromTheTimeItRingsOrElseReachedByAnyCallOff()
            throws SchedulerException {
        Scheduler real = RamQuartz.create();
        try {
            AlarmSchedule kept = new AlarmSchedule(real, times,
                mock(org.springframework.transaction.PlatformTransactionManager.class));
            Instant at = Instant.parse("2026-03-02T07:09:00Z");
            Instant unsaid = at.minus(AlarmService.SNOOZE);
            kept.snooze(1, 4, at, at);
            forget(real, "set");

            assertThat(kept.cancelSnoozeSetBy(1, 4, unsaid.minusMillis(1))).isFalse();
            assertThat(kept.cancelSnoozeSetBy(1, 4, unsaid)).isTrue();

            kept.snooze(1, 4, at, at);
            forget(real, "set");
            forget(real, "fingerprint");
            assertThat(kept.cancelSnoozeSetBy(1, 4, Instant.EPOCH)).isTrue();
        } finally {
            shutDown(real);
        }
    }

    /** As a job stored by other means might be: without one of the things it was built from. */
    private static void forget(Scheduler real, String key) throws SchedulerException {
        JobDetail job = real.getJobDetail(Jobs.snoozeJob(1));
        assertThat(job.getJobDataMap().remove(key)).isNotNull();
        real.addJob(job, true, true);
    }

    private static void shutDown(Scheduler real) {
        try {
            real.shutdown();
        } catch (SchedulerException e) {
            throw new IllegalStateException(e);
        }
    }
}
