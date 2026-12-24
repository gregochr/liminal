package org.gregochr.liminal.service;

import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.repository.AlarmRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.quartz.JobKey;
import org.quartz.Scheduler;
import org.quartz.SchedulerException;
import org.quartz.Trigger;
import org.quartz.impl.matchers.GroupMatcher;

import java.time.Instant;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Startup reconciliation: every enabled alarm is restored, and only dead snoozes are removed. */
@ExtendWith(MockitoExtension.class)
class AlarmReconcilerTest {

    private static final JobKey SNOOZE = JobKey.jobKey("snooze-7", "snooze");
    // Far from now in both directions, so the test cannot depend on when it runs.
    private static final Date PAST = Date.from(Instant.parse("2000-01-01T07:00:00Z"));
    private static final Date FUTURE = Date.from(Instant.parse("2999-01-01T07:00:00Z"));

    @Mock private AlarmRepository alarmRepository;
    @Mock private SchedulerService schedulerService;
    @Mock private Scheduler scheduler;

    private AlarmReconciler reconciler;

    @BeforeEach
    void setUp() {
        reconciler = new AlarmReconciler(alarmRepository, schedulerService, scheduler);
    }

    @Test
    void startupSweepsSnoozesAndThenSchedulesEveryEnabledAlarm() throws SchedulerException {
        Alarm first = Alarm.builder().id(11L).build();
        Alarm second = Alarm.builder().id(12L).build();
        snoozeJobs(SNOOZE);
        doReturn(List.of()).when(scheduler).getTriggersOfJob(SNOOZE);
        when(alarmRepository.findEnabledWithDays()).thenReturn(List.of(first, second));

        reconciler.reconcileOnStartup();

        InOrder order = inOrder(scheduler, schedulerService);
        order.verify(scheduler).deleteJob(SNOOZE);
        order.verify(schedulerService).scheduleAlarm(first);
        order.verify(schedulerService).scheduleAlarm(second);
    }

    @Test
    void anAlarmThatCannotBeScheduledDoesNotStopTheRest() throws SchedulerException {
        Alarm broken = Alarm.builder().id(11L).build();
        Alarm healthy = Alarm.builder().id(12L).build();
        when(alarmRepository.findEnabledWithDays()).thenReturn(List.of(broken, healthy));
        doThrow(new SchedulerException("bad trigger")).when(schedulerService).scheduleAlarm(broken);

        reconciler.reconcileAlarms(0);

        verify(schedulerService).scheduleAlarm(healthy);
    }

    @Test
    void aSnoozeWithNoTriggerIsRemovedAndCounted() throws SchedulerException {
        snoozeJobs(SNOOZE);
        doReturn(List.of()).when(scheduler).getTriggersOfJob(SNOOZE);

        assertThat(reconciler.clearExpiredSnoozes()).isEqualTo(1);

        verify(scheduler).deleteJob(SNOOZE);
    }

    @Test
    void snoozesWhoseTriggersHaveAllPassedOrEndedAreRemoved() throws SchedulerException {
        JobKey other = JobKey.jobKey("snooze-8", "snooze");
        Trigger passed = firingNext(PAST);
        Trigger ended = firingNext(null);
        snoozeJobs(SNOOZE, other);
        doReturn(List.of(passed)).when(scheduler).getTriggersOfJob(SNOOZE);
        doReturn(List.of(ended)).when(scheduler).getTriggersOfJob(other);

        assertThat(reconciler.clearExpiredSnoozes()).isEqualTo(2);

        verify(scheduler).deleteJob(SNOOZE);
        verify(scheduler).deleteJob(other);
    }

    @Test
    void aSnoozeStillDueToFireIsKept() throws SchedulerException {
        Trigger pending = firingNext(FUTURE);
        snoozeJobs(SNOOZE);
        doReturn(List.of(pending)).when(scheduler).getTriggersOfJob(SNOOZE);

        assertThat(reconciler.clearExpiredSnoozes()).isZero();

        verify(scheduler, never()).deleteJob(SNOOZE);
    }

    @Test
    void aSchedulerThatCannotBeReadDoesNotStopTheAlarmsBeingRestored() throws SchedulerException {
        Alarm alarm = Alarm.builder().id(11L).build();
        when(scheduler.getJobKeys(GroupMatcher.jobGroupEquals("snooze")))
                .thenThrow(new SchedulerException("store down"));
        when(alarmRepository.findEnabledWithDays()).thenReturn(List.of(alarm));

        reconciler.reconcileOnStartup();

        verify(schedulerService).scheduleAlarm(alarm);
    }

    private void snoozeJobs(JobKey... keys) throws SchedulerException {
        Set<JobKey> set = new LinkedHashSet<>(List.of(keys));
        when(scheduler.getJobKeys(GroupMatcher.jobGroupEquals("snooze"))).thenReturn(set);
    }

    private static Trigger firingNext(Date next) {
        Trigger trigger = mock(Trigger.class);
        when(trigger.getNextFireTime()).thenReturn(next);
        return trigger;
    }
}
