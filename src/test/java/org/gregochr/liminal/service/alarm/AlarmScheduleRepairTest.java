package org.gregochr.liminal.service.alarm;

import org.quartz.JobPersistenceException;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.ParameterizedTest;
import org.gregochr.liminal.support.RamQuartz;
import java.time.Instant;
import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.model.AlarmType;
import org.gregochr.liminal.model.User;
import org.junit.jupiter.api.Test;
import org.quartz.JobDetail;
import org.quartz.Scheduler;
import org.quartz.SchedulerException;
import org.quartz.Trigger;
import org.quartz.TriggerBuilder;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.DayOfWeek;
import java.time.LocalTime;
import java.util.Date;
import java.util.List;

import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** When an alarm's schedule is rebuilt and when it is left alone. */
class AlarmScheduleRepairTest {

    private final Scheduler quartz = mock(Scheduler.class);
    private final AlarmTimes times = AlarmTimesTest.times("UTC");
    private final AlarmSchedule schedule = new AlarmSchedule(quartz, times, mock(PlatformTransactionManager.class));
    private final Alarm alarm = Alarm.builder().id(1L).user(User.builder().id(4L).build())
        .alarmType(AlarmType.RECURRING).days(List.of(DayOfWeek.MONDAY)).wakeTime(LocalTime.of(7, 0)).enabled(true)
        .build();
    private final Trigger trigger = TriggerBuilder.newTrigger().withIdentity(Jobs.alarmTrigger(1))
        .startAt(new Date(0)).build();

    private JobDetail job() {
        return Jobs.job(Jobs.alarmJob(1), 1, 4, false, times.fingerprint(alarm));
    }

    private void holds(JobDetail job, Trigger held) throws SchedulerException {
        when(quartz.getJobDetail(Jobs.alarmJob(1))).thenReturn(job);
        when(quartz.getTrigger(Jobs.alarmTrigger(1))).thenReturn(held);
        when(quartz.getTriggerState(Jobs.alarmTrigger(1))).thenReturn(Trigger.TriggerState.NORMAL);
    }

    /** A rebuild takes the old trigger away first. */
    private void rebuilt(int times) throws SchedulerException {
        verify(quartz, times(times)).unscheduleJob(Jobs.alarmTrigger(1));
    }

    @Test
    void aScheduleThatIsRightIsLeftAlone() throws SchedulerException {
        holds(job(), trigger);

        schedule.repair(alarm);

        verify(quartz, never()).unscheduleJob(Jobs.alarmTrigger(1));
    }

    @Test
    void aTriggerWhoseJobIsGoneIsRebuilt() throws SchedulerException {
        holds(null, trigger);

        schedule.repair(alarm);

        rebuilt(1);
    }

    @Test
    void aJobWithoutItsTriggerIsRebuilt() throws SchedulerException {
        holds(job(), null);

        schedule.repair(alarm);

        rebuilt(1);
    }

    @Test
    void aScheduleBuiltFromAnotherTimeIsRebuilt() throws SchedulerException {
        holds(job(), trigger);
        alarm.setWakeTime(LocalTime.of(9, 0));

        schedule.repair(alarm);

        rebuilt(1);
    }

    @Test
    void aSnoozeThatIsWaitingAsItShouldIsLeftAlone() throws SchedulerException {
        JobDetail snooze = Jobs.job(Jobs.snoozeJob(1), 1, 4, true, "");
        Trigger waiting = TriggerBuilder.newTrigger().withIdentity(Jobs.snoozeTrigger(1)).startAt(new Date(0))
            .build();
        when(quartz.getJobDetail(Jobs.snoozeJob(1))).thenReturn(snooze);
        when(quartz.getTrigger(Jobs.snoozeTrigger(1))).thenReturn(waiting);
        when(quartz.getTriggerState(Jobs.snoozeTrigger(1))).thenReturn(Trigger.TriggerState.NORMAL);

        schedule.repairSnooze(alarm, Instant.EPOCH);

        verify(quartz).getJobDetail(Jobs.snoozeJob(1));
        verify(quartz).getTrigger(Jobs.snoozeTrigger(1));
        verify(quartz).getTriggerState(Jobs.snoozeTrigger(1));
        verifyNoMoreInteractions(quartz);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aSnoozeRebuiltForItsUnreadableTriggerKeepsWhenItWasFirstSet(boolean itsJobIsThere)
            throws SchedulerException {
        Scheduler real = RamQuartz.create();
        try {
            Scheduler broken = spy(real);
            AlarmSchedule kept = new AlarmSchedule(broken, times, mock(PlatformTransactionManager.class));
            Instant now = Instant.parse("2026-03-02T07:00:00Z");
            Instant set = now.minusSeconds(300);
            if (itsJobIsThere) {
                kept.snooze(1, 4, now.plusSeconds(240), set);
            }
            doThrow(new JobPersistenceException("unreadable")).when(broken).getTrigger(Jobs.snoozeTrigger(1));
            doReturn(true).when(broken).checkExists(Jobs.snoozeTrigger(1));

            kept.repairSnooze(alarm, now);

            assertThat(real.getJobDetail(Jobs.snoozeJob(1)).getJobDataMap().getString(Jobs.SET))
                .isEqualTo((itsJobIsThere ? set : now).toString());
        } finally {
            real.shutdown();
        }
    }
}
