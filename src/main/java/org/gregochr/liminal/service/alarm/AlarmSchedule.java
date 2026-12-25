package org.gregochr.liminal.service.alarm;

import lombok.extern.slf4j.Slf4j;
import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.model.AlarmType;
import org.quartz.CronScheduleBuilder;
import org.quartz.JobDataMap;
import org.quartz.JobDetail;
import org.quartz.JobKey;
import org.quartz.Scheduler;
import org.quartz.SchedulerException;
import org.quartz.SimpleScheduleBuilder;
import org.quartz.Trigger;
import org.quartz.TriggerBuilder;
import org.quartz.TriggerKey;
import org.quartz.impl.matchers.GroupMatcher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.Date;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.TimeZone;

/**
 * The alarms and snoozes as Quartz holds them. Every trigger ignores misfires, which keeps the time a firing was due:
 * that time decides between ringing late and telling that the alarm was missed. Every call is a transaction, or takes
 * part in the caller's: outside one, Quartz's statements commit one by one and a trigger can be left half written.
 *
 * <p>A trigger that cannot be read stops Quartz from firing any trigger at all, so it is always removed without being
 * read, and the check rebuilds it.
 */
@Component
@Slf4j
public class AlarmSchedule {

    private final Scheduler scheduler;
    private final AlarmTimes times;
    private final TransactionTemplate transactions;

    /** Makes it. */
    public AlarmSchedule(Scheduler scheduler, AlarmTimes times, PlatformTransactionManager manager) {
        this.scheduler = scheduler;
        this.times = times;
        this.transactions = new TransactionTemplate(manager);
    }

    /** A call to Quartz. */
    private interface Call<T> {
        T run() throws SchedulerException;
    }

    /** A call to Quartz that answers nothing. */
    private interface Action {
        void run() throws SchedulerException;
    }

    private <T> T quartz(Call<T> call) {
        return transactions.execute(status -> {
            try {
                return call.run();
            } catch (SchedulerException e) {
                throw new ScheduleException(e);
            }
        });
    }

    private void change(Action action) {
        quartz(() -> {
            action.run();
            return null;
        });
    }

    /**
     * Makes an alarm's schedule what the alarm now says. An enabled one whose schedule is already right is left alone:
     * a firing that is due but not yet taken is not thrown away by saving something else about it. A disabled one's
     * schedule is removed.
     */
    public void set(Alarm alarm) {
        if (Boolean.TRUE.equals(alarm.getEnabled())) {
            repair(alarm);
        } else {
            removeAlarm(alarm.getId());
        }
    }

    /**
     * Puts an alarm's job and trigger, replacing what is there; {@code from} keeps a repeating alarm's due time. The
     * old trigger is removed first: Quartz's replacing of a one-off's trigger by a repeating one, or the other way,
     * leaves a trigger that cannot be read.
     */
    private void put(Alarm alarm, Date from) {
        JobDetail job = Jobs.job(Jobs.alarmJob(alarm.getId()), alarm.getId(), alarm.getUser().getId(), false,
            times.fingerprint(alarm));
        Trigger trigger = trigger(alarm, from);
        change(() -> {
            scheduler.unscheduleJob(trigger.getKey());
            scheduler.scheduleJob(job, Set.of(trigger), true);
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
        remove(Jobs.alarmTrigger(alarmId), Jobs.alarmJob(alarmId));
    }

    /** Removes the alarm's snooze, waiting or ringing. */
    public void cancelSnooze(long alarmId) {
        remove(Jobs.snoozeTrigger(alarmId), Jobs.snoozeJob(alarmId));
    }

    /**
     * Removes this user's snooze of an alarm if it had been set by then: one set since is left, however late this runs.
     *
     * @return whether there was one to remove
     */
    public boolean cancelSnoozeSetBy(long alarmId, long userId, Instant by) {
        return quartz(() -> {
            JobDetail job = scheduler.getJobDetail(Jobs.snoozeJob(alarmId));
            if (job == null || job.getJobDataMap().getLong(Jobs.USER_ID) != userId
                    || setAt(job).filter(set -> set.isAfter(by)).isPresent()) {
                return false;
            }
            delete(Jobs.snoozeTrigger(alarmId), Jobs.snoozeJob(alarmId));
            return true;
        });
    }

    /**
     * When a snooze was set. One that does not say was set the length of a snooze before it rings; empty if its job
     * says neither, and such a one is reached by any call-off.
     */
    private static Optional<Instant> setAt(JobDetail job) {
        JobDataMap data = job.getJobDataMap();
        if (data.containsKey(Jobs.SET)) {
            return Optional.of(Instant.parse(data.getString(Jobs.SET)));
        }
        String mark = data.getString(Jobs.FINGERPRINT);
        return mark == null || mark.isEmpty() ? Optional.empty()
            : Optional.of(AlarmFiring.Due.unsaid(true, Instant.parse(mark)));
    }

    /** Which snooze is stored for an alarm, if one is. */
    public Optional<String> snoozeMark(long alarmId) {
        return quartz(() -> Optional.ofNullable(scheduler.getJobDetail(Jobs.snoozeJob(alarmId)))
            .map(job -> job.getJobDataMap().getString(Jobs.FINGERPRINT)));
    }

    /** Removes that snooze and no other: one set since is left, however late this runs. */
    public void cancelSnooze(long alarmId, String mark) {
        change(() -> {
            JobDetail job = scheduler.getJobDetail(Jobs.snoozeJob(alarmId));
            if (job != null && mark.equals(job.getJobDataMap().getString(Jobs.FINGERPRINT))) {
                delete(Jobs.snoozeTrigger(alarmId), Jobs.snoozeJob(alarmId));
            }
        });
    }

    /** A trigger that completes while it is being removed makes Quartz fail once, so it is tried twice. */
    private void remove(TriggerKey trigger, JobKey job) {
        change(() -> {
            try {
                delete(trigger, job);
            } catch (SchedulerException e) {
                log.info("A schedule changed while it was being removed; trying again — {}", job);
                delete(trigger, job);
            }
        });
    }

    private void delete(TriggerKey trigger, JobKey job) throws SchedulerException {
        scheduler.unscheduleJob(trigger);
        scheduler.deleteJob(job);
    }

    /**
     * A trigger, or empty if there is none; {@code unreadable} is run instead if there is one that cannot be read.
     *
     * @throws SchedulerException if nothing about it can be told, as when the database is down
     */
    private Optional<Trigger> read(TriggerKey key, Action unreadable) throws SchedulerException {
        try {
            return Optional.ofNullable(scheduler.getTrigger(key));
        } catch (SchedulerException e) {
            if (!scheduler.checkExists(key)) {
                throw e;
            }
            log.error("A trigger could not be read and is replaced — {}", key, e);
            unreadable.run();
            return Optional.empty();
        }
    }

    /**
     * Makes an enabled alarm's schedule right, and leaves one that is right alone, so that a firing it has missed is
     * not lost: it is rebuilt if it was built from something else, if its job or trigger is gone or cannot be read, or
     * if its trigger is in error.
     */
    public void repair(Alarm alarm) {
        change(() -> {
            boolean[] replaced = new boolean[1];
            Optional<Trigger> trigger = read(Jobs.alarmTrigger(alarm.getId()), () -> {
                put(alarm, null);
                replaced[0] = true;
            });
            if (!replaced[0]) {
                repair(alarm, trigger.orElse(null));
            }
        });
    }

    private void repair(Alarm alarm, Trigger trigger) throws SchedulerException {
        JobDetail job = scheduler.getJobDetail(Jobs.alarmJob(alarm.getId()));
        if (job == null || trigger == null
                || !times.fingerprint(alarm).equals(job.getJobDataMap().getString(Jobs.FINGERPRINT))) {
            log.info("An alarm has no schedule, or one that is out of date; it is built — alarmId={}", alarm.getId());
            put(alarm, null);
        } else if (scheduler.getTriggerState(trigger.getKey()) == Trigger.TriggerState.ERROR) {
            log.warn("An alarm's trigger was in error and is rebuilt — alarmId={}", alarm.getId());
            put(alarm, trigger.getNextFireTime());
        }
    }

    /**
     * Removes a snooze that can never ring, rebuilds one whose trigger is in error, and has one whose trigger cannot
     * be read ring at once.
     */
    public void repairSnooze(Alarm alarm, Instant now) {
        long alarmId = alarm.getId();
        change(() -> {
            JobDetail job = scheduler.getJobDetail(Jobs.snoozeJob(alarmId));
            boolean[] replaced = new boolean[1];
            Optional<Trigger> trigger = read(Jobs.snoozeTrigger(alarmId), () -> {
                // Set when it was first set, so that a call-off made since still reaches it.
                snooze(alarmId, alarm.getUser().getId(), now, job == null ? now : setAt(job).orElse(now));
                replaced[0] = true;
            });
            if (job == null || replaced[0]) {
                return;
            }
            if (trigger.isEmpty()) {
                scheduler.deleteJob(job.getKey());
            } else if (scheduler.getTriggerState(trigger.get().getKey()) == Trigger.TriggerState.ERROR) {
                log.warn("A snooze's trigger was in error and is rebuilt — alarmId={}", alarmId);
                scheduler.scheduleJob(job, Set.of(snoozeTrigger(alarmId, trigger.get().getStartTime())), true);
            }
        });
    }

    /** Removes unreadable triggers that are no alarm's and no snooze's, such as Quartz's own for recovery. */
    public void clearUnreadableLeftovers() {
        change(() -> {
            for (String group : scheduler.getTriggerGroupNames()) {
                if (!Jobs.ALARMS.equals(group) && !Jobs.SNOOZES.equals(group)) {
                    clearUnreadable(group);
                }
            }
        });
    }

    private void clearUnreadable(String group) throws SchedulerException {
        for (TriggerKey key : scheduler.getTriggerKeys(GroupMatcher.triggerGroupEquals(group))) {
            read(key, () -> scheduler.unscheduleJob(key));
        }
    }

    private static Trigger snoozeTrigger(long alarmId, Date at) {
        return TriggerBuilder.newTrigger().withIdentity(Jobs.snoozeTrigger(alarmId)).startAt(at)
            .withSchedule(once()).build();
    }

    /** Puts a snooze that rings at a time, replacing any job of one that is ringing now. */
    public void snooze(long alarmId, long userId, Instant at, Instant set) {
        JobDetail job = Jobs.job(Jobs.snoozeJob(alarmId), alarmId, userId, true, at.toString());
        job.getJobDataMap().put(Jobs.SET, set.toString());
        change(() -> {
            scheduler.unscheduleJob(Jobs.snoozeTrigger(alarmId));
            scheduler.scheduleJob(job, Set.of(snoozeTrigger(alarmId, Date.from(at))), true);
        });
    }

    /**
     * Whether the snooze that is firing is still wanted: its job is there until it is cancelled or replaced. If that
     * cannot be read, it is.
     */
    public boolean snoozeStands(long alarmId, String mark) {
        try {
            return quartz(() -> {
                JobDetail job = scheduler.getJobDetail(Jobs.snoozeJob(alarmId));
                return job != null && job.getJobDataMap().getString(Jobs.FINGERPRINT).equals(mark);
            });
        } catch (RuntimeException e) {
            log.warn("A snooze could not be looked up as it fired; it rings — alarmId={}: {}", alarmId,
                e.getClass().getSimpleName());
            return true;
        }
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
