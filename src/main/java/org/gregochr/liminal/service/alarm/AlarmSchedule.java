package org.gregochr.liminal.service.alarm;

import lombok.extern.slf4j.Slf4j;
import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.model.AlarmType;
import org.quartz.CronScheduleBuilder;
import org.quartz.JobDetail;
import org.quartz.Scheduler;
import org.quartz.SchedulerException;
import org.quartz.SimpleScheduleBuilder;
import org.quartz.Trigger;
import org.quartz.TriggerBuilder;
import org.quartz.TriggerKey;
import org.quartz.impl.matchers.GroupMatcher;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Date;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.TimeZone;

/**
 * The alarms and snoozes as Quartz holds them. Every trigger ignores misfires, which keeps the time a firing was due:
 * that time decides between ringing late and telling that the alarm was missed. Calls made inside a transaction take
 * part in it.
 */
@Component
@Slf4j
public class AlarmSchedule {

    private final Scheduler scheduler;
    private final AlarmTimes times;

    /** Makes it. */
    public AlarmSchedule(Scheduler scheduler, AlarmTimes times) {
        this.scheduler = scheduler;
        this.times = times;
    }

    /** A call to Quartz. */
    private interface Call<T> {
        T run() throws SchedulerException;
    }

    private static <T> T quartz(Call<T> call) {
        try {
            return call.run();
        } catch (SchedulerException e) {
            throw new ScheduleException(e);
        }
    }

    /** Schedules an enabled alarm afresh, or removes a disabled one's schedule. */
    public void set(Alarm alarm) {
        if (Boolean.TRUE.equals(alarm.getEnabled())) {
            put(alarm, null);
        } else {
            removeAlarm(alarm.getId());
        }
    }

    /** Puts an alarm's job and trigger, replacing what is there; {@code from} keeps a repeating alarm's due time. */
    private void put(Alarm alarm, Date from) {
        JobDetail job = Jobs.job(Jobs.alarmJob(alarm.getId()), alarm.getId(), alarm.getUser().getId(), false,
            times.fingerprint(alarm));
        Trigger trigger = trigger(alarm, from);
        quartz(() -> {
            scheduler.scheduleJob(job, Set.of(trigger), true);
            return null;
        });
        log.info("Alarm scheduled — alarmId={}, next={}", alarm.getId(), trigger.getFireTimeAfter(new Date()));
    }

    private Trigger trigger(Alarm alarm, Date from) {
        TriggerBuilder<Trigger> builder = TriggerBuilder.newTrigger().withIdentity(Jobs.alarmTrigger(alarm.getId()));
        if (alarm.getAlarmType() == AlarmType.ONE_OFF) {
            return builder.startAt(Date.from(times.oneOffDue(alarm))).withSchedule(once()).build();
        }
        if (from != null) {
            builder.startAt(from);
        }
        return builder.withSchedule(CronScheduleBuilder.cronSchedule(times.cron(alarm))
            .withMisfireHandlingInstructionIgnoreMisfires()
            .inTimeZone(TimeZone.getTimeZone(times.zone())))
            .build();
    }

    private static SimpleScheduleBuilder once() {
        return SimpleScheduleBuilder.simpleSchedule().withMisfireHandlingInstructionIgnoreMisfires();
    }

    /** Removes an alarm's own schedule, not its snooze. */
    public void removeAlarm(long alarmId) {
        quartz(() -> scheduler.deleteJob(Jobs.alarmJob(alarmId)));
    }

    /**
     * Makes an enabled alarm's schedule right, and leaves one that is right alone, so that a firing it has missed is
     * not lost: it is rebuilt if it was built from something else, if its job or trigger is gone, or if its trigger is
     * in error.
     */
    public void repair(Alarm alarm) {
        quartz(() -> {
            JobDetail job = scheduler.getJobDetail(Jobs.alarmJob(alarm.getId()));
            Trigger trigger = scheduler.getTrigger(Jobs.alarmTrigger(alarm.getId()));
            if (job == null || trigger == null
                    || !times.fingerprint(alarm).equals(job.getJobDataMap().getString(Jobs.FINGERPRINT))) {
                put(alarm, null);
            } else if (scheduler.getTriggerState(trigger.getKey()) == Trigger.TriggerState.ERROR) {
                log.warn("An alarm's trigger was in error and is rebuilt — alarmId={}", alarm.getId());
                put(alarm, trigger.getNextFireTime());
            }
            return null;
        });
    }

    /** Removes a snooze that can never ring, and rebuilds one whose trigger is in error. */
    public void repairSnooze(long alarmId) {
        quartz(() -> {
            JobDetail job = scheduler.getJobDetail(Jobs.snoozeJob(alarmId));
            if (job == null) {
                return null;
            }
            Trigger trigger = scheduler.getTrigger(Jobs.snoozeTrigger(alarmId));
            if (trigger == null) {
                scheduler.deleteJob(job.getKey());
            } else if (scheduler.getTriggerState(trigger.getKey()) == Trigger.TriggerState.ERROR) {
                log.warn("A snooze's trigger was in error and is rebuilt — alarmId={}", alarmId);
                scheduler.scheduleJob(job, Set.of(snoozeTrigger(alarmId, trigger.getStartTime())), true);
            }
            return null;
        });
    }

    private static Trigger snoozeTrigger(long alarmId, Date at) {
        return TriggerBuilder.newTrigger().withIdentity(Jobs.snoozeTrigger(alarmId)).startAt(at)
            .withSchedule(once()).build();
    }

    /** Puts a snooze that rings at a time, replacing any job of one that is ringing now. */
    public void snooze(long alarmId, long userId, Instant at) {
        JobDetail job = Jobs.job(Jobs.snoozeJob(alarmId), alarmId, userId, true, "");
        quartz(() -> {
            scheduler.scheduleJob(job, Set.of(snoozeTrigger(alarmId, Date.from(at))), true);
            return null;
        });
    }

    /** When the alarm's snooze rings, if one is waiting. One whose time has come is no longer waiting. */
    public Optional<Instant> snoozedUntil(long alarmId) {
        return quartz(() -> {
            TriggerKey key = Jobs.snoozeTrigger(alarmId);
            Trigger trigger = scheduler.getTrigger(key);
            if (trigger == null || scheduler.getTriggerState(key) == Trigger.TriggerState.COMPLETE) {
                return Optional.empty();
            }
            return Optional.of(trigger.getStartTime().toInstant());
        });
    }

    /** Removes the alarm's snooze, waiting or ringing. */
    public void cancelSnooze(long alarmId) {
        quartz(() -> scheduler.deleteJob(Jobs.snoozeJob(alarmId)));
    }

    /** The alarms that have a job or a snooze. */
    public Set<Long> alarmIds() {
        return quartz(() -> {
            Set<Long> ids = new HashSet<>();
            scheduler.getJobKeys(GroupMatcher.jobGroupEquals(Jobs.ALARMS))
                .forEach(key -> ids.add(Jobs.alarmId(key)));
            scheduler.getJobKeys(GroupMatcher.jobGroupEquals(Jobs.SNOOZES))
                .forEach(key -> ids.add(Jobs.alarmId(key)));
            return ids;
        });
    }
}
