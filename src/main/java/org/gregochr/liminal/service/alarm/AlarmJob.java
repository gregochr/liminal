package org.gregochr.liminal.service.alarm;

import org.quartz.JobDataMap;
import org.quartz.JobExecutionContext;
import org.quartz.Scheduler;
import org.springframework.scheduling.quartz.QuartzJobBean;

import java.time.Instant;

/** The Quartz job of an alarm or a snooze. It works out when the firing was due and hands it on. */
public class AlarmJob extends QuartzJobBean {

    private final AlarmFiring firing;

    /** Quartz builds a job for each firing through the application context, which supplies this. */
    public AlarmJob(AlarmFiring firing) {
        this.firing = firing;
    }

    @Override
    protected void executeInternal(JobExecutionContext context) {
        JobDataMap data = context.getMergedJobDataMap();
        boolean snooze = data.getBoolean(Jobs.SNOOZE);
        Instant due = due(context);
        firing.run(new AlarmFiring.Due(data.getLong(Jobs.ALARM_ID), data.getLong(Jobs.USER_ID), due, snooze,
            mark(context, data), asked(data, snooze, due)));
    }

    private static Instant asked(JobDataMap data, boolean snooze, Instant due) {
        return snooze && data.containsKey(Jobs.SET) ? Instant.parse(data.getString(Jobs.SET))
            : AlarmFiring.Due.unsaid(snooze, due);
    }

    /** A recovered alarm rings whatever it has been moved to since: it is the firing that was cut short. */
    private static String mark(JobExecutionContext context, JobDataMap data) {
        return context.isRecovering() && !data.getBoolean(Jobs.SNOOZE) ? null : data.getString(Jobs.FINGERPRINT);
    }

    /** A recovered firing runs on a trigger of Quartz's own, which carries the time the first one was due. */
    private static Instant due(JobExecutionContext context) {
        if (context.isRecovering()) {
            return Instant.ofEpochMilli(Long.parseLong(context.getMergedJobDataMap()
                .getString(Scheduler.FAILED_JOB_ORIGINAL_TRIGGER_SCHEDULED_FIRETIME_IN_MILLISECONDS)));
        }
        return context.getScheduledFireTime().toInstant();
    }
}
