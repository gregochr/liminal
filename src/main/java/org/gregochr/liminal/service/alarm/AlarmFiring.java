package org.gregochr.liminal.service.alarm;

import lombok.extern.slf4j.Slf4j;
import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.model.AlarmType;
import org.gregochr.liminal.repository.AlarmRepository;
import org.gregochr.liminal.service.engine.Engine;
import org.gregochr.liminal.service.push.NotificationService;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/**
 * What happens when Quartz says an alarm or a snooze is due. It returns only once the firing is saved, cancelled or
 * given up, so that one cut short is fired again after the restart.
 */
@Component
@Slf4j
public class AlarmFiring {

    private final AlarmRepository alarms;
    private final AlarmSchedule schedule;
    private final AlarmTimes times;
    private final AlarmLocks locks;
    private final Engine engine;
    private final NotificationService notifications;
    private final Clock clock;
    private final TransactionTemplate transactions;

    /** Makes it. */
    public AlarmFiring(AlarmRepository alarms, AlarmSchedule schedule, AlarmTimes times, AlarmLocks locks,
            Engine engine, NotificationService notifications, Clock clock, PlatformTransactionManager manager) {
        this.alarms = alarms;
        this.schedule = schedule;
        this.times = times;
        this.locks = locks;
        this.engine = engine;
        this.notifications = notifications;
        this.clock = clock;
        this.transactions = new TransactionTemplate(manager);
    }

    /**
     * One firing.
     *
     * @param alarmId the alarm
     * @param userId whose it was when it was scheduled, used if the alarm cannot be read
     * @param due when it was due
     * @param snooze whether it is a snooze, which rings whether or not the alarm is enabled
     */
    public record Due(long alarmId, long userId, Instant due, boolean snooze) {
    }

    /** Rings the alarm if it should still ring, and waits until that is settled. */
    public void run(Due firing) {
        try {
            locks.with(firing.alarmId(), () -> begin(firing)).join();
        } catch (RuntimeException e) {
            log.error("A wake could not be started — alarmId={}", firing.alarmId(), e);
            notifications.alert(firing.userId(), "Alarm failed", "liminal could not start your alarm.");
        }
        if (!firing.snooze()) {
            locks.run(firing.alarmId(), () -> retireOneOff(firing));
        }
    }

    private CompletableFuture<Void> begin(Due firing) {
        Optional<Alarm> alarm;
        try {
            alarm = alarms.findById(firing.alarmId());
        } catch (RuntimeException e) {
            log.warn("An alarm could not be read as it fired; it rings all the same — alarmId={}: {}",
                firing.alarmId(), e.getClass().getSimpleName());
            return ring(firing, firing.userId());
        }
        if (alarm.isEmpty() || !firing.snooze() && !stillDue(alarm.get(), firing)) {
            return CompletableFuture.completedFuture(null);
        }
        return ring(firing, alarm.get().getUser().getId());
    }

    /** An enabled alarm, and not one of several missed firings of which only the last counts. */
    private boolean stillDue(Alarm alarm, Due firing) {
        Instant now = clock.instant();
        return Boolean.TRUE.equals(alarm.getEnabled())
            && times.nextAfter(alarm, firing.due()).filter(next -> !next.isAfter(now)).isEmpty();
    }

    private CompletableFuture<Void> ring(Due firing, long userId) {
        log.info("Alarm fired — alarmId={}, due={}, snooze={}", firing.alarmId(), firing.due(), firing.snooze());
        cancelWaitingSnooze(firing.alarmId());
        return engine.fire(firing.alarmId(), userId, firing.due());
    }

    /** A firing replaces a snooze still waiting. A snooze that is itself ringing is not waiting. */
    private void cancelWaitingSnooze(long alarmId) {
        try {
            if (schedule.snoozedUntil(alarmId).isPresent()) {
                schedule.cancelSnooze(alarmId);
            }
        } catch (RuntimeException e) {
            log.warn("A pending snooze could not be cancelled — alarmId={}: {}", alarmId,
                e.getClass().getSimpleName());
        }
    }

    /** A one-off that has had its firing is over, also when it was stopped or given up before it was saved. */
    private void retireOneOff(Due firing) {
        try {
            transactions.executeWithoutResult(status -> alarms.findById(firing.alarmId())
                .filter(alarm -> alarm.getAlarmType() == AlarmType.ONE_OFF)
                .filter(alarm -> !times.oneOffDue(alarm).isAfter(firing.due()))
                .ifPresent(alarm -> alarms.disableIfOfType(alarm.getId(), AlarmType.ONE_OFF)));
        } catch (RuntimeException e) {
            log.warn("A one-off alarm could not be switched off — alarmId={}: {}", firing.alarmId(),
                e.getClass().getSimpleName());
        }
    }
}
