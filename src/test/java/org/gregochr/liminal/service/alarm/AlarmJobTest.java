package org.gregochr.liminal.service.alarm;

import org.junit.jupiter.api.Test;
import org.quartz.JobDataMap;
import org.quartz.JobExecutionContext;
import org.quartz.SchedulerContext;
import org.quartz.SchedulerException;
import org.quartz.TriggerBuilder;
import org.quartz.Scheduler;

import java.time.Instant;
import java.util.Date;
import java.util.Map;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AlarmJobTest {

    private final AlarmFiring firing = mock(AlarmFiring.class);
    private final JobExecutionContext context = mock(JobExecutionContext.class);

    private void data(Map<String, Object> extra) throws SchedulerException {
        Scheduler scheduler = mock(Scheduler.class);
        when(scheduler.getContext()).thenReturn(new SchedulerContext());
        when(context.getScheduler()).thenReturn(scheduler);
        when(context.getTrigger()).thenReturn(TriggerBuilder.newTrigger().build());
        when(context.getJobDetail()).thenReturn(Jobs.job(Jobs.alarmJob(3), 3, 4, true, ""));
        JobDataMap data = new JobDataMap(Map.of("alarmId", 3L, "userId", 4L, "snooze", true,
            "fingerprint", "mark"));
        data.putAll(extra);
        when(context.getMergedJobDataMap()).thenReturn(data);
    }

    @Test
    void handsOnTheTimeTheFiringWasDue() throws SchedulerException {
        data(Map.of());
        when(context.getScheduledFireTime()).thenReturn(new Date(5000));

        new AlarmJob(firing).execute(context);

        verify(firing).run(new AlarmFiring.Due(3, 4, Instant.ofEpochMilli(5000), true, "mark"));
    }

    @Test
    void aRecoveredFiringKeepsTheTimeTheFirstOneWasDue() throws SchedulerException {
        data(Map.of(Scheduler.FAILED_JOB_ORIGINAL_TRIGGER_SCHEDULED_FIRETIME_IN_MILLISECONDS, "7000"));
        when(context.isRecovering()).thenReturn(true);
        when(context.getScheduledFireTime()).thenReturn(new Date(9000));

        new AlarmJob(firing).execute(context);

        verify(firing).run(new AlarmFiring.Due(3, 4, Instant.ofEpochMilli(7000), true, "mark"));
    }

    @Test
    void aRecoveredAlarmCarriesNoMarkSoThatItRingsWhateverItHasBeenMovedTo() throws SchedulerException {
        data(Map.of("snooze", false,
            Scheduler.FAILED_JOB_ORIGINAL_TRIGGER_SCHEDULED_FIRETIME_IN_MILLISECONDS, "7000"));
        when(context.isRecovering()).thenReturn(true);

        new AlarmJob(firing).execute(context);

        verify(firing).run(new AlarmFiring.Due(3, 4, Instant.ofEpochMilli(7000), false, null));
    }

    @Test
    void anAlarmFiringAsScheduledCarriesTheMarkOfItsSchedule() throws SchedulerException {
        data(Map.of("snooze", false));
        when(context.getScheduledFireTime()).thenReturn(new Date(5000));

        new AlarmJob(firing).execute(context);

        verify(firing).run(new AlarmFiring.Due(3, 4, Instant.ofEpochMilli(5000), false, "mark"));
    }

    @Test
    void aSnoozeHandsOnWhenItWasSet() throws SchedulerException {
        data(Map.of("set", "1970-01-01T00:00:01Z"));
        when(context.getScheduledFireTime()).thenReturn(new Date(5000));

        new AlarmJob(firing).execute(context);

        verify(firing).run(new AlarmFiring.Due(3, 4, Instant.ofEpochMilli(5000), true, "mark",
            Instant.ofEpochMilli(1000)));
    }
}
