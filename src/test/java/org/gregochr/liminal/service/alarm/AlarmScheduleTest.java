package org.gregochr.liminal.service.alarm;

import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.model.AlarmType;
import org.gregochr.liminal.model.User;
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
import java.time.LocalTime;
import java.util.Date;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** What cannot be provoked in a real scheduler: triggers in error, and a scheduler that fails. */
class AlarmScheduleTest {

    private final Scheduler quartz = mock(Scheduler.class);
    private final AlarmTimes times = AlarmTimesTest.times("UTC");
    private final AlarmSchedule schedule = new AlarmSchedule(quartz, times);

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

        schedule.repairSnooze(1);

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
}
