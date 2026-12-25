package org.gregochr.liminal.service.alarm;

import lombok.extern.slf4j.Slf4j;
import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.repository.AlarmRepository;
import org.gregochr.liminal.service.UserNews;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Makes the schedule agree with the alarms: every enabled alarm has a right schedule, and jobs without an enabled
 * alarm go, except a pending snooze of an alarm that still exists. Run at start-up and every few minutes after.
 */
@Component
@Slf4j
public class ScheduleCheck {

    private final AlarmRepository alarms;
    private final AlarmSchedule schedule;
    private final AlarmLocks locks;
    private final FiringLedger ledger;
    private final OneOffs oneOffs;
    private final Clock clock;
    private final StoreBound store;
    private final UserNews news;
    private final Set<Long> failing = ConcurrentHashMap.newKeySet();

    /** Makes it. */
    public ScheduleCheck(AlarmRepository alarms, AlarmSchedule schedule, AlarmLocks locks, FiringLedger ledger,
            OneOffs oneOffs, Clock clock, StoreBound store, UserNews news) {
        this.alarms = alarms;
        this.schedule = schedule;
        this.locks = locks;
        this.ledger = ledger;
        this.oneOffs = oneOffs;
        this.clock = clock;
        this.store = store;
        this.news = news;
    }

    /** Checks everything; one alarm that fails does not keep the others from being checked. */
    public void run() {
        clearLeftovers();
        cancelOwedSnoozes();
        Set<Long> ids = new HashSet<>(schedule.alarmIds());
        store.get(alarms::findEnabledWithDays).forEach(alarm -> ids.add(alarm.getId()));
        int failed = 0;
        for (long id : ids) {
            try {
                locks.run(id, () -> check(id));
                failing.remove(id);
            } catch (RuntimeException e) {
                failed++;
                if (failing.add(id)) {
                    log.error("An alarm's schedule could not be checked — alarmId={}", id, e);
                }
            }
        }
        if (failed > 0) {
            throw new IllegalStateException(failed + " alarm schedules could not be checked");
        }
        log.debug("Alarm schedules checked — alarms={}", ids.size());
    }

    /** A failure here does not keep the alarms from being checked. */
    private void clearLeftovers() {
        try {
            schedule.clearUnreadableLeftovers();
        } catch (RuntimeException e) {
            log.warn("Leftover triggers could not be checked: {}", e.getClass().getSimpleName());
        }
    }

    /** The snoozes a person called off that could not then be cancelled; one set since is left. */
    private void cancelOwedSnoozes() {
        ledger.cancelsOwed().forEach((owner, at) -> {
            try {
                locks.run(owner.alarmId(), () -> {
                    schedule.cancelSnoozeSetBy(owner.alarmId(), owner.userId(), at);
                    ledger.cancelled(owner.userId(), owner.alarmId(), at);
                    news.changed(owner.userId());
                });
            } catch (RuntimeException e) {
                log.warn("A snooze that was called off is still to be cancelled — alarmId={}: {}", owner.alarmId(),
                    e.getClass().getSimpleName());
            }
        });
    }

    /** An alarm being got going is left alone: its job is in use, and it is checked again in a few minutes. */
    private void check(long id) {
        if (ledger.inFlight(id) || !settled(id)) {
            return;
        }
        // Bounded: the alarm's lock is held, and a stop waits for it.
        Optional<Alarm> alarm = store.get(() -> alarms.findById(id));
        alarm.filter(found -> Boolean.TRUE.equals(found.getEnabled()))
            .ifPresentOrElse(schedule::repair, () -> schedule.removeAlarm(id));
        if (alarm.isPresent()) {
            schedule.repairSnooze(alarm.get(), clock.instant());
        } else {
            schedule.cancelSnooze(id);
        }
    }

    /** A one-off that has rung and is still on is switched off, not scheduled and rung again. */
    private boolean settled(long id) {
        return ledger.owed(id).map(due -> retired(id, due)).orElse(true);
    }

    /** As {@link #settled}, and the screens of its owner are told once it is off. */
    private boolean retired(long id, Instant due) {
        // Read first: once it is switched off the debt is paid, and this is not looked at again.
        Optional<Alarm> before = store.get(() -> alarms.findById(id));
        boolean off = oneOffs.retire(id, due);
        if (off) {
            before.ifPresent(alarm -> news.changed(alarm.getUser().getId()));
        }
        return off;
    }
}
