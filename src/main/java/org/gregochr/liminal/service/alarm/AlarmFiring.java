package org.gregochr.liminal.service.alarm;

import lombok.extern.slf4j.Slf4j;
import org.gregochr.liminal.homecontrol.Contained;
import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.repository.AlarmRepository;
import org.gregochr.liminal.service.UserNews;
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
    private final StoreBound store;
    private final UserNews news;

    /** Makes it. */
    public AlarmFiring(AlarmRepository alarms, AlarmSchedule schedule, AlarmTimes times, AlarmLocks locks,
            FiringLedger ledger, OneOffs oneOffs, Engine engine, NotificationService notifications, Clock clock,
            StoreBound store, UserNews news) {
        this.alarms = alarms;
        this.schedule = schedule;
        this.times = times;
        this.locks = locks;
        this.ledger = ledger;
        this.oneOffs = oneOffs;
        this.engine = engine;
        this.notifications = notifications;
        this.clock = clock;
        this.store = store;
        this.news = news;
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
     * @param asked when what is firing was asked for, which a later call-off reaches: the time due for an alarm, the
     *     time it was set for a snooze
     */
    public record Due(long alarmId, long userId, Instant due, boolean snooze, String mark, Instant asked) {

        /** A firing whose job does not say when it was asked for. */
        public Due(long alarmId, long userId, Instant due, boolean snooze, String mark) {
            this(alarmId, userId, due, snooze, mark, unsaid(snooze, due));
        }

        /** A snooze that does not say was set the length of a snooze before it rings. */
        static Instant unsaid(boolean snooze, Instant due) {
            return snooze ? due.minus(AlarmService.SNOOZE) : due;
        }
    }

    /** What a read of the alarm found, kept apart from a read that failed. */
    private record Read(Optional<Alarm> alarm) {
    }

    /**
     * Rings the alarm if it should still ring, and waits until that is settled. Nothing here waits for the database
     * longer than a bound: one that does not answer is one that cannot be read, and the alarm rings.
     */
    public void run(Due firing) {
        FiringResult result = Contained.call(() -> begun(firing).join(), log,
            "A wake could not be started — alarmId=" + firing.alarmId());
        if (result == null) {
            Contained.call(Executors.callable(() -> notifications.alert(firing.userId(), "Alarm failed",
                "liminal could not start your alarm.")), log,
                "A failed alarm could not be told — alarmId=" + firing.alarmId());
        }
        settle(firing);
    }

    /**
     * Retires a one-off, and lets the firing go whatever fails: one left in flight would never be looked at by the
     * schedule check again.
     */
    private void settle(Due firing) {
        try {
            locks.run(firing.alarmId(), () -> finished(firing));
        } catch (AlarmBusyException e) {
            // The schedule check switches a one-off off later.
            if (!firing.snooze()) {
                ledger.owe(firing.alarmId(), firing.due());
            }
        } finally {
            ledger.ended(firing.userId(), firing.alarmId());
            // A one-off may be off now, and a snooze gone.
            news.changed(firing.userId());
        }
    }

    private CompletableFuture<FiringResult> begun(Due firing) {
        try {
            return locks.with(firing.alarmId(), () -> begin(firing));
        } catch (AlarmBusyException e) {
            log.warn("An alarm's lock was not free as it fired; it goes on without — alarmId={}", firing.alarmId());
            return begin(firing);
        }
    }

    private void finished(Due firing) {
        if (!firing.snooze()) {
            oneOffs.retire(firing.alarmId(), firing.due());
        }
    }

    private CompletableFuture<FiringResult> begin(Due firing) {
        ledger.began(firing.userId(), firing.alarmId());
        if (cancelled(firing)) {
            return CompletableFuture.completedFuture(FiringResult.CANCELLED);
        }
        Read read = Contained.call(() -> new Read(store.get(() -> alarms.findById(firing.alarmId()))), log,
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
     * Whether it was called off while it waited: stopped at or after the time it fell due, or a snooze whose job
     * somebody deleted or replaced.
     */
    private boolean cancelled(Due firing) {
        return calledOff(firing) || firing.snooze() && !snoozeStands(firing);
    }

    private boolean calledOff(Due firing) {
        return ledger.calledOff(firing.userId(), firing.alarmId(), firing.snooze(), firing.asked());
    }

    private boolean snoozeStands(Due firing) {
        Boolean stands = Contained.call(() -> store.get(() -> schedule.snoozeStands(firing.alarmId(), firing.mark())),
            log, "A snooze could not be looked up as it fired; it rings — alarmId=" + firing.alarmId());
        return stands == null || stands;
    }

    /** Whether the saved record says it was stopped at or after the time it fell due, before a restart perhaps. */
    private static boolean stoppedSince(Alarm alarm, Due firing) {
        return FiringLedger.covers(alarm.getStoppedAt(), firing.asked());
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

    /**
     * Hands the firing to the engine before anything more is asked of the database. A Stop pressed while the alarm was
     * being read is looked for on both sides of that: one that lands in between is seen by the second look, or else
     * reaches the engine after the firing does.
     */
    private CompletableFuture<FiringResult> ring(Due firing, long userId) {
        if (calledOff(firing)) {
            return CompletableFuture.completedFuture(FiringResult.CANCELLED);
        }
        // Before the hand-over: a stop that lands late then knows to leave this one be.
        ledger.rang(userId, firing.alarmId(), firing.due());
        log.info("Alarm fired — alarmId={}, due={}, snooze={}", firing.alarmId(), firing.due(), firing.snooze());
        // Taken before the hand-over: what a person snoozes once the wake is there is not the snooze it replaces.
        Instant handOver = clock.instant();
        CompletableFuture<FiringResult> fired = engine.fire(firing.alarmId(), userId, firing.due());
        if (calledOff(firing)) {
            engine.stopWake(userId, firing.alarmId());
        }
        cancelWaitingSnooze(firing, userId, handOver);
        return fired;
    }

    /** A firing replaces a snooze still waiting. A snooze that is itself ringing is not waiting. */
    private void cancelWaitingSnooze(Due firing, long userId, Instant handOver) {
        if (firing.snooze()) {
            return;
        }
        long alarmId = firing.alarmId();
        Contained.call(() -> store.get(() -> schedule.cancelSnoozeSetBy(alarmId, userId, handOver)), log,
            "A pending snooze could not be cancelled — alarmId=" + alarmId);
    }
}
