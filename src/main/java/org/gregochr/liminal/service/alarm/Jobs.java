package org.gregochr.liminal.service.alarm;

import org.quartz.JobBuilder;
import org.quartz.JobDetail;
import org.quartz.JobKey;
import org.quartz.TriggerKey;

/** The names under which alarms and snoozes are kept in Quartz. */
final class Jobs {

    static final String ALARMS = "alarms";
    static final String SNOOZES = "snooze";

    static final String ALARM_ID = "alarmId";
    static final String USER_ID = "userId";
    static final String SNOOZE = "snooze";
    static final String FINGERPRINT = "fingerprint";
    static final String SET = "set";

    private Jobs() {
    }

    static JobKey alarmJob(long alarmId) {
        return new JobKey("alarm-" + alarmId, ALARMS);
    }

    static TriggerKey alarmTrigger(long alarmId) {
        return new TriggerKey("trigger-" + alarmId, ALARMS);
    }

    static JobKey snoozeJob(long alarmId) {
        return new JobKey("snooze-" + alarmId, SNOOZES);
    }

    static TriggerKey snoozeTrigger(long alarmId) {
        return new TriggerKey("snooze-" + alarmId, SNOOZES);
    }

    static long alarmId(JobKey key) {
        return Long.parseLong(key.getName().substring(key.getName().indexOf('-') + 1));
    }

    /** A job that is run again if liminal goes while it is running. */
    static JobDetail job(JobKey key, long alarmId, long userId, boolean snooze, String fingerprint) {
        return JobBuilder.newJob(AlarmJob.class)
            .withIdentity(key)
            .usingJobData(ALARM_ID, alarmId)
            .usingJobData(USER_ID, userId)
            .usingJobData(SNOOZE, snooze)
            .usingJobData(FINGERPRINT, fingerprint)
            .requestRecovery(true)
            .build();
    }
}
