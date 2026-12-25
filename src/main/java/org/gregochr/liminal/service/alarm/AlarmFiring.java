package org.gregochr.liminal.service.alarm;

import lombok.extern.slf4j.Slf4j;
import org.gregochr.liminal.homecontrol.Contained;
import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.repository.AlarmRepository;
import org.gregochr.liminal.service.engine.Engine;
import org.gregochr.liminal.service.engine.FiringResult;
import org.gregochr.liminal.service.push.NotificationService;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;

/**
 * What happens when Quartz says an alarm or a snooze is due. It returns only once the firing is saved, cancelled or
 * given up, so that one cut short is fired again after the restart.
 *
 * <p>Whatever is thrown here, an error included, goes no further than the step it was thrown in: a wake that cannot be
 * started is told, and what follows a firing is still done.
 */
@Component
@Slf4j
public class AlarmFiring {

    private final AlarmRepository alarms;
    private final AlarmSchedule schedule;
    private final AlarmTimes times;
    private final AlarmLocks locks;
    private final FiringLedger ledger;
    private final OneOffs oneOffs;
    private final Engine engine;
    private final NotificationService notifications;
    private final Clock clock;

    /** Makes it. */
    public AlarmFiring(AlarmRepository alarms, AlarmSchedule schedule, AlarmTimes times, AlarmLocks locks,
            FiringLedger ledger, OneOffs oneOffs, Engine engine, NotificationService notifications, Clock clock) {
        this.alarms = alarms;
        this.schedule = schedule;
        this.times = times;
        this.locks = locks;
        this.ledger = ledger;
        this.oneOffs = oneOffs;
        this.engine = engine;
        this.notifications = notifications;
        this.clock = clock;
    }

    /**
     * One firing.
     *
     * @param alarmId the alarm
     * @param userId whose it was when it was scheduled, used if the alarm cannot be read
     * @param due when it was due
     * @param snooze whether it is a snooze, which rings whether or not the alarm is enabled
     * @param mark for a snooze, which one it is; for an alarm, what its schedule was built from, or null for a firing
     *     recovered after a restart
     */
    public record Due(long alarmId, long userId, Instant due, boolean snooze, String mark) {
    }

    /** What a read of the alarm found, kept apart from a read that failed. */
    private record Read(Optional<Alarm> alarm) {
    }

    /** Rings the alarm if it should still ring, and waits until that is settled. */
    public void run(Due firing) {
        FiringResult result = Contained.call(() -> locks.with(firing.alarmId(), () -> begin(firing)).join(), log,
            "A wake could not be started — alarmId=" + firing.alarmId());
        if (result == null) {
            Contained.call(Executors.callable(() -> notifications.alert(firing.userId(), "Alarm failed",
                "liminal could not start your alarm.")), log,
                "A failed alarm could not be told — alarmId=" + firing.alarmId());
        }
        locks.run(firing.alarmId(), () -> {
            try {
                if (!firing.snooze()) {
                    oneOffs.retire(firing.alarmId(), firing.due());
                }
            } finally {
                ledger.ended(firing.alarmId());
            }
        });
    }

    private CompletableFuture<FiringResult> begin(Due firing) {
        ledger.began(firing.alarmId());
        if (cancelled(firing)) {
            return CompletableFuture.completedFuture(FiringResult.CANCELLED);
        }
        Read read = Contained.call(() -> new Read(alarms.findById(firing.alarmId())), log,
            "An alarm could not be read as it fired; it rings all the same — alarmId=" + firing.alarmId());
        if (read == null) {
            return ring(firing, firing.userId());
        }
        Optional<Alarm> alarm = read.alarm();
        if (alarm.isEmpty() || stoppedSince(alarm.get(), firing)
                || !firing.snooze() && (moved(alarm.get(), firing) || !stillDue(alarm.get(), firing))) {
            return CompletableFuture.completedFuture(FiringResult.CANCELLED);
        }
        return ring(firing, alarm.get().getUser().getId());
    }

    /**
     * Whether it was called off while it waited for the lock: a snooze whose job somebody deleted or replaced, or an
     * alarm stopped at or after the time it fell due.
     */
    private boolean cancelled(Due firing) {
        return firing.snooze() ? !schedule.snoozeStands(firing.alarmId(), firing.mark())
            : ledger.stoppedSince(firing.userId(), firing.alarmId(), firing.due());
    }

    /** Whether the saved record says it was stopped at or after the time it fell due, before a restart perhaps. */
    private static boolean stoppedSince(Alarm alarm, Due firing) {
        return alarm.getStoppedAt() != null && !alarm.getStoppedAt().isBefore(firing.due());
    }

    /** Whether the alarm has been set for another time since the schedule that fired was built. */
    private boolean moved(Alarm alarm, Due firing) {
        boolean moved = firing.mark() != null && !times.fingerprint(alarm).equals(firing.mark());
        if (moved) {
            log.info("An alarm was moved as it fell due and does not ring at its old time — alarmId={}",
                firing.alarmId());
        }
        return moved;
    }

    /** An enabled alarm, and not one of several missed firings of which only the last counts. */
    private boolean stillDue(Alarm alarm, Due firing) {
        Instant now = clock.instant();
        return Boolean.TRUE.equals(alarm.getEnabled())
            && times.nextAfter(alarm, firing.due()).filter(next -> !next.isAfter(now)).isEmpty();
    }

    private CompletableFuture<FiringResult> ring(Due firing, long userId) {
        log.info("Alarm fired — alarmId={}, due={}, snooze={}", firing.alarmId(), firing.due(), firing.snooze());
        cancelWaitingSnooze(firing.alarmId());
        return engine.fire(firing.alarmId(), userId, firing.due());
    }

    /** A firing replaces a snooze still waiting. A snooze that is itself ringing is not waiting. */
    private void cancelWaitingSnooze(long alarmId) {
        Contained.call(Executors.callable(() -> {
            if (schedule.snoozedUntil(alarmId).isPresent()) {
                schedule.cancelSnooze(alarmId);
            }
        }), log, "A pending snooze could not be cancelled — alarmId=" + alarmId);
    }
}
