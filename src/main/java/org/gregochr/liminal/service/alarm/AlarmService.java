package org.gregochr.liminal.service.alarm;

import lombok.extern.slf4j.Slf4j;
import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.repository.AlarmRepository;
import org.gregochr.liminal.repository.UserRepository;
import org.gregochr.liminal.service.ConflictException;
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
    private final Clock clock;
    private final TransactionTemplate transactions;

    /** Makes it. */
    public AlarmService(AlarmRepository alarms, UserRepository users, AlarmSchedule schedule, AlarmRules rules,
            AlarmLocks locks, Engine engine, Clock clock, PlatformTransactionManager manager) {
        this.alarms = alarms;
        this.users = users;
        this.schedule = schedule;
        this.rules = rules;
        this.locks = locks;
        this.engine = engine;
        this.clock = clock;
        this.transactions = new TransactionTemplate(manager);
    }

    /** The user's alarms. */
    public List<Alarm> list(long userId) {
        return alarms.findByUserId(userId);
    }

    /** Creates and schedules an alarm. The owner is the caller, never anything in the request. */
    public Alarm create(long userId, Alarm wanted) {
        rules.check(wanted);
        return transactions.execute(status -> {
            Alarm alarm = new Alarm();
            alarm.setUser(users.getReferenceById(userId));
            rules.apply(wanted, alarm);
            Alarm saved = alarms.save(alarm);
            schedule.set(saved);
            log.info("Alarm created — alarmId={}, userId={}", saved.getId(), userId);
            return saved;
        });
    }

    /** Changes an alarm. A wake that is running is left alone unless the change switches the alarm off. */
    public Alarm update(long userId, long id, Alarm wanted) {
        return locks.with(id, () -> {
            owned(userId, id);
            rules.check(wanted);
            boolean off = Boolean.FALSE.equals(wanted.getEnabled());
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
                    engine.stopWake(id);
                }
            }
        });
    }

    /** Switches an alarm on or off. Off also cancels its snooze and stops its wake. */
    public Alarm setEnabled(long userId, long id, boolean enabled) {
        return locks.with(id, () -> {
            Alarm before = owned(userId, id);
            if (enabled) {
                before.setEnabled(true);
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
                    engine.stopWake(id);
                }
            }
        });
    }

    /** Deletes an alarm with its snooze, and stops its wake. */
    public void delete(long userId, long id) {
        locks.run(id, () -> {
            owned(userId, id);
            try {
                transactions.executeWithoutResult(status -> {
                    alarms.delete(owned(userId, id));
                    schedule.removeAlarm(id);
                    schedule.cancelSnooze(id);
                });
                log.info("Alarm deleted — alarmId={}, userId={}", id, userId);
            } finally {
                engine.stopWake(id);
            }
        });
    }

    /** Snoozes a wake that is running or being started. The snooze is stored before the music is stopped. */
    public PendingSnooze snooze(long userId, long id) {
        return locks.with(id, () -> {
            owned(userId, id);
            if (schedule.snoozedUntil(id).isPresent()) {
                throw new ConflictException("This alarm is already snoozed.");
            }
            if (!live(userId, id)) {
                throw new ConflictException("This alarm is not ringing, so there is nothing to snooze.");
            }
            Instant at = clock.instant().plus(SNOOZE);
            transactions.executeWithoutResult(status -> schedule.snooze(id, userId, at));
            engine.stopWake(id);
            log.info("Snoozed — alarmId={}, restartAt={}", id, at);
            return new PendingSnooze(id, at);
        });
    }

    private boolean live(long userId, long id) {
        return engine.sessions(userId).stream()
            .anyMatch(session -> Long.valueOf(id).equals(session.alarmId()) && session.phase().live());
    }

    /** Cancels a pending snooze. */
    public void cancelSnooze(long userId, long id) {
        locks.run(id, () -> {
            owned(userId, id);
            schedule.cancelSnooze(id);
        });
    }

    /**
     * Stops an alarm: cancels its snooze and stops its wake, and a failure of the one does not skip the other. When
     * the database cannot be read, a wake the engine holds for this user is stopped all the same.
     */
    public CompletableFuture<StopOutcome> stop(long userId, long id) {
        return locks.with(id, () -> {
            requireOwnedOrRinging(userId, id);
            RuntimeException failed = null;
            try {
                schedule.cancelSnooze(id);
            } catch (RuntimeException e) {
                failed = e;
            }
            CompletableFuture<StopOutcome> outcome = engine.stopWake(id);
            if (failed != null) {
                throw failed;
            }
            return outcome;
        });
    }

    private void requireOwnedOrRinging(long userId, long id) {
        try {
            owned(userId, id);
        } catch (DataAccessException | TransactionException e) {
            if (engine.sessions(userId).stream().noneMatch(session -> Long.valueOf(id).equals(session.alarmId()))) {
                throw e;
            }
            log.warn("An alarm could not be read; its wake is stopped all the same — alarmId={}", id);
        }
    }

    private Alarm owned(long userId, long id) {
        return alarms.findByIdAndUserId(id, userId).orElseThrow(() -> new AlarmNotFoundException(id));
    }
}
