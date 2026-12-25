package org.gregochr.liminal.service.alarm;

import lombok.extern.slf4j.Slf4j;
import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.repository.AlarmRepository;
import org.gregochr.liminal.repository.UserRepository;
import org.gregochr.liminal.service.ConflictException;
import org.gregochr.liminal.service.UnavailableException;
import org.gregochr.liminal.service.UserNews;
import org.gregochr.liminal.service.engine.Engine;
import org.gregochr.liminal.session.StopOutcome;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * A user's alarms. The row and its schedule change in one transaction, so an alarm shown as on is always scheduled.
 * A running wake is stopped after the commit, under the alarm's lock.
 */
@Service
@Slf4j
public class AlarmService {

    /** How long a snooze lasts. */
    static final Duration SNOOZE = Duration.ofMinutes(9);

    private final AlarmRepository alarms;
    private final UserRepository users;
    private final AlarmSchedule schedule;
    private final AlarmRules rules;
    private final AlarmLocks locks;
    private final Engine engine;
    private final FiringLedger ledger;
    private final UserNews news;
    private final Clock clock;
    private final TransactionTemplate transactions;
    private final StoreBound store;

    /** Makes it. */
    public AlarmService(AlarmRepository alarms, UserRepository users, AlarmSchedule schedule, AlarmRules rules,
            AlarmLocks locks, Engine engine, FiringLedger ledger, UserNews news, Clock clock,
            PlatformTransactionManager manager, StoreBound store) {
        this.alarms = alarms;
        this.users = users;
        this.schedule = schedule;
        this.rules = rules;
        this.locks = locks;
        this.engine = engine;
        this.ledger = ledger;
        this.news = news;
        this.clock = clock;
        this.transactions = new TransactionTemplate(manager);
        this.store = store;
    }

    /** The user's alarms. */
    public List<Alarm> list(long userId) {
        return alarms.findByUserId(userId);
    }

    /** Creates and schedules an alarm. The owner is the caller, never anything in the request. */
    public Alarm create(long userId, Alarm wanted) {
        rules.check(wanted);
        Alarm created = transactions.execute(status -> {
            Alarm alarm = new Alarm();
            alarm.setUser(users.getReferenceById(userId));
            rules.apply(wanted, alarm);
            Alarm saved = alarms.save(alarm);
            schedule.set(saved);
            log.info("Alarm created — alarmId={}, userId={}", saved.getId(), userId);
            return saved;
        });
        news.changed(userId);
        return created;
    }

    /** Changes an alarm. A wake that is running is left alone unless the change switches the alarm off. */
    public Alarm update(long userId, long id, Alarm wanted) {
        return locks.with(id, () -> {
            boolean off = Boolean.FALSE.equals(wanted.getEnabled());
            ownedOrStop(userId, id, off);
            rules.check(wanted);
            try {
                return transactions.execute(status -> {
                    Alarm alarm = owned(userId, id);
                    rules.apply(wanted, alarm);
                    Alarm saved = alarms.save(alarm);
                    schedule.set(saved);
                    if (off) {
                        schedule.cancelSnooze(id);
                    }
                    return saved;
                });
            } finally {
                if (off) {
                    engine.stopWake(userId, id);
                }
                news.changed(userId);
            }
        });
    }

    /** Switches an alarm on or off. Off also cancels its snooze and stops its wake. */
    public Alarm setEnabled(long userId, long id, boolean enabled) {
        return locks.with(id, () -> {
            Alarm before = ownedOrStop(userId, id, !enabled);
            if (enabled) {
                rules.check(before);
            }
            try {
                return transactions.execute(status -> {
                    Alarm alarm = owned(userId, id);
                    alarm.setEnabled(enabled);
                    Alarm saved = alarms.save(alarm);
                    schedule.set(saved);
                    if (!enabled) {
                        schedule.cancelSnooze(id);
                    }
                    return saved;
                });
            } finally {
                if (!enabled) {
                    engine.stopWake(userId, id);
                }
                news.changed(userId);
            }
        });
    }

    /** Deletes an alarm with its snooze, and stops its wake. */
    public void delete(long userId, long id) {
        locks.run(id, () -> {
            ownedOrStop(userId, id, true);
            try {
                transactions.executeWithoutResult(status -> {
                    alarms.delete(owned(userId, id));
                    schedule.removeAlarm(id);
                    schedule.cancelSnooze(id);
                });
                log.info("Alarm deleted — alarmId={}, userId={}", id, userId);
            } finally {
                engine.stopWake(userId, id);
                news.changed(userId);
            }
        });
    }

    /** Snoozes a wake that is running or being started. The snooze is stored before the music is stopped. */
    public PendingSnooze snooze(long userId, long id) {
        if (!engine.loaded()) {
            throw new UnavailableException("liminal is still starting up. Try again in a moment.");
        }
        Instant asked = clock.instant();
        return store.get(() -> locks.with(id, () -> snoozed(userId, id, asked)));
    }

    private PendingSnooze snoozed(long userId, long id, Instant asked) {
        owned(userId, id);
        if (schedule.snoozedUntil(id).isPresent()) {
            throw new ConflictException("This alarm is already snoozed.");
        }
        if (!holds(userId, id, true)) {
            throw new ConflictException("This alarm is not ringing, so there is nothing to snooze.");
        }
        Instant at = clock.instant().plus(SNOOZE);
        transactions.executeWithoutResult(status -> schedule.snooze(id, userId, at));
        // A Stop pressed while this waited for the database wins: a snooze landing late must not ring.
        if (ledger.stoppedSince(userId, id, asked)) {
            schedule.cancelSnooze(id, at.toString());
            throw new ConflictException("This alarm was stopped.");
        }
        engine.stopWake(userId, id);
        news.changed(userId);
        log.info("Snoozed — alarmId={}, restartAt={}", id, at);
        return new PendingSnooze(id, at);
    }

    private boolean holds(long userId, long id, boolean onlyLive) {
        return engine.sessions(userId).stream().anyMatch(
            session -> Long.valueOf(id).equals(session.alarmId()) && (!onlyLive || session.phase().live()));
    }

    /** Cancels a pending snooze. */
    public void cancelSnooze(long userId, long id) {
        store.run(() -> locks.run(id, () -> {
            owned(userId, id);
            schedule.cancelSnooze(id);
            news.changed(userId);
        }));
    }

    /**
     * Stops an alarm: its wake, and its snooze. An engine that holds the alarm for this user, or has yet to load what
     * it holds, is told first, before any lock or the database, which may be slow or gone while the music plays. It is
     * told again under the alarm's lock, for a firing that was on its way. When the database cannot be read, the
     * answer is then the engine's. The time is saved with the alarm before the lock is waited for: a firing Quartz
     * has already taken is run again if liminal restarts before it is done, and must not ring then.
     */
    public CompletableFuture<StopOutcome> stop(long userId, long id) {
        Instant pressed = clock.instant();
        // One being got going, and not yet the engine's, is stopped too: it may be waiting for the database.
        boolean held = holds(userId, id, false) || !engine.loaded() || ledger.inFlight(userId, id);
        // Kept before the engine is told: a firing looks for it after handing itself over.
        if (held) {
            ledger.stopped(userId, id, pressed);
        }
        CompletableFuture<StopOutcome> first = held ? engine.stopWake(userId, id)
            : CompletableFuture.completedFuture(StopOutcome.NO_SESSION);
        try {
            return store.get(() -> saved(userId, id, pressed, first));
        } catch (DataAccessException | TransactionException e) {
            if (held) {
                log.warn("The database failed while an alarm was stopped; its wake is stopped — alarmId={}", id);
                return first;
            }
            throw e;
        } finally {
            news.changed(userId);
        }
    }

    /** What the database keeps of a Stop, and the snooze it cancels. */
    private CompletableFuture<StopOutcome> saved(long userId, long id, Instant pressed,
            CompletableFuture<StopOutcome> first) {
        transactions.executeWithoutResult(status -> alarms.markStopped(id, userId, pressed));
        return locks.with(id, () -> {
            owned(userId, id);
            ledger.stopped(userId, id, clock.instant());
            return first.thenCombine(cancelAndStop(userId, id), AlarmService::both);
        });
    }

    private CompletableFuture<StopOutcome> cancelAndStop(long userId, long id) {
        CompletableFuture<StopOutcome> outcome;
        boolean snoozed = false;
        try {
            snoozed = schedule.snoozedUntil(id).isPresent();
            schedule.cancelSnooze(id);
        } finally {
            outcome = engine.stopWake(userId, id);
        }
        return snoozed ? outcome.thenApply(AlarmService::calledOff) : outcome;
    }

    /**
     * What two stops of one alarm came to. The second may find quiet what the first has just paused: that was still
     * stopped. Otherwise what the second has to say counts, unless it found nothing at all.
     */
    private static StopOutcome both(StopOutcome before, StopOutcome after) {
        boolean firstSaysMore = after == StopOutcome.NO_SESSION
            || after == StopOutcome.QUIET && before == StopOutcome.STOPPING;
        return firstSaysMore ? before : after;
    }

    private static StopOutcome calledOff(StopOutcome engineSaid) {
        return engineSaid == StopOutcome.NO_SESSION || engineSaid == StopOutcome.QUIET
            ? StopOutcome.STOPPING : engineSaid;
    }

    /**
     * The alarm, before a change to it. If it cannot be read and the change would stop its wake, a wake the engine
     * knows to be this user's is stopped all the same: the failure of one does not skip the other.
     */
    private Alarm ownedOrStop(long userId, long id, boolean stops) {
        try {
            return owned(userId, id);
        } catch (DataAccessException | TransactionException e) {
            if (stops && holds(userId, id, false)) {
                log.warn("The database failed as an alarm was changed; its wake is stopped — alarmId={}", id);
                engine.stopWake(userId, id);
                news.changed(userId);
            }
            throw e;
        }
    }

    private Alarm owned(long userId, long id) {
        return alarms.findByIdAndUserId(id, userId).orElseThrow(() -> new AlarmNotFoundException(id));
    }
}
