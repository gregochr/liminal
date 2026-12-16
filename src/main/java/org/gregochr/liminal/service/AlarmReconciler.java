package org.gregochr.liminal.service;

import lombok.extern.slf4j.Slf4j;
import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.repository.AlarmRepository;
import org.quartz.JobKey;
import org.quartz.Scheduler;
import org.quartz.SchedulerException;
import org.quartz.Trigger;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.Date;
import java.util.List;

/**
 * Re-registers alarms with Quartz on startup, and clears snoozes that expired while the
 * application was down.
 *
 * <p>This closes the half of the design that was documented but never implemented. Alarm
 * triggers were only ever created by {@code AlarmService} CRUD, so with the previous
 * in-memory job store a restart cancelled every alarm silently: the rows stayed in the
 * database, the UI kept listing them as enabled, and the scheduler held nothing.
 *
 * <p>Runs on {@link ApplicationReadyEvent} rather than {@code @PostConstruct} so the
 * scheduler, datasource and repositories are all fully started first.
 *
 * <p><strong>Idempotent by design.</strong> With a JDBC job store the triggers usually
 * already exist, so this is normally a no-op that logs what it found.
 * {@code SchedulerService.scheduleAlarm} replaces an existing job rather than duplicating it,
 * which is what makes re-running safe — including after a crash mid-reconcile.
 */
@Component
@Slf4j
public class AlarmReconciler {

    private final AlarmRepository alarmRepository;
    private final SchedulerService schedulerService;
    private final Scheduler scheduler;

    /** Creates the reconciler with the alarm store and the scheduler. */
    public AlarmReconciler(AlarmRepository alarmRepository,
                           SchedulerService schedulerService,
                           Scheduler scheduler) {
        this.alarmRepository = alarmRepository;
        this.schedulerService = schedulerService;
        this.scheduler = scheduler;
    }

    /** Rebuilds every enabled alarm's schedule once the application is ready, so a restart never loses one. */
    @EventListener(ApplicationReadyEvent.class)
    public void reconcileOnStartup() {
        int expiredSnoozes = clearExpiredSnoozes();
        reconcileAlarms(expiredSnoozes);
    }

    /** Schedules every enabled alarm afresh, replacing any trigger left over from an earlier configuration. */
    public void reconcileAlarms(int expiredSnoozes) {
        List<Alarm> enabled = alarmRepository.findEnabledWithDays();

        int scheduled = 0;
        int failed = 0;
        for (Alarm alarm : enabled) {
            try {
                schedulerService.scheduleAlarm(alarm);
                scheduled++;
            } catch (Exception e) {
                // One bad alarm must not stop the rest being restored. An alarm that cannot
                // be scheduled is exactly the silent failure this class exists to prevent,
                // so it is logged at ERROR rather than swallowed.
                failed++;
                log.error("Startup reconcile — failed to schedule alarmId={}: {}",
                        alarm.getId(), e.getMessage(), e);
            }
        }

        log.info("Startup reconcile complete — enabled={}, scheduled={}, failed={}, expiredSnoozesCleared={}",
                enabled.size(), scheduled, failed, expiredSnoozes);
    }

    /**
     * Removes snooze jobs whose fire time has already passed.
     *
     * <p>Needed because the triggers now persist. A snooze is a one-shot nine minutes out;
     * with the previous in-memory store a restart discarded it, but a persisted one would sit
     * in the database waiting. The trigger's misfire policy already prevents it firing late,
     * and this stops the dead job lingering and blocking a fresh snooze on the same alarm.
     */
    int clearExpiredSnoozes() {
        int cleared = 0;
        try {
            for (JobKey key : scheduler.getJobKeys(
                    org.quartz.impl.matchers.GroupMatcher.jobGroupEquals("snooze"))) {
                if (isExpired(key)) {
                    scheduler.deleteJob(key);
                    cleared++;
                    log.info("Startup reconcile — removed expired snooze job {}", key);
                }
            }
        } catch (SchedulerException e) {
            log.warn("Startup reconcile — could not sweep expired snoozes: {}", e.getMessage());
        }
        return cleared;
    }

    private boolean isExpired(JobKey key) throws SchedulerException {
        List<? extends Trigger> triggers = scheduler.getTriggersOfJob(key);
        if (triggers.isEmpty()) {
            return true;   // a snooze job with no trigger can never fire
        }
        Date now = new Date();
        return triggers.stream().allMatch(t -> {
            Date next = t.getNextFireTime();
            return next == null || next.before(now);
        });
    }
}
