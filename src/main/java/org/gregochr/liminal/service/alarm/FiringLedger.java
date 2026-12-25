package org.gregochr.liminal.service.alarm;

import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * What is remembered about firings for as long as the app runs: which are being got going and which were handed to
 * the engine, what their owner has called off, and which one-offs could not yet be switched off.
 *
 * <p>The rule of a call-off: what a person has stopped, switched off, deleted or un-snoozed does not ring, whatever
 * the database is doing. It reaches what had been asked for by then: an alarm's firing that had fallen due, and a
 * snooze that had been set. What is asked for afterwards rings.
 */
@Component
public class FiringLedger {

    /** How long a call-off is remembered: far longer than a snooze waits or a firing is got going. */
    static final Duration KEPT = Duration.ofDays(2);

    private final Map<Owner, Integer> inFlight = new ConcurrentHashMap<>();
    private final Map<Owner, Instant> calledOff = new ConcurrentHashMap<>();
    private final Map<Owner, Instant> snoozesCalledOff = new ConcurrentHashMap<>();
    private final Map<Owner, Instant> cancelsOwed = new ConcurrentHashMap<>();
    private final Map<Owner, Instant> rang = new ConcurrentHashMap<>();
    private final Map<Long, Instant> owed = new ConcurrentHashMap<>();

    /** Whose alarm: one user's stop says nothing about another's. */
    record Owner(long userId, long alarmId) {
    }

    void began(long userId, long alarmId) {
        inFlight.merge(new Owner(userId, alarmId), 1, Integer::sum);
    }

    void ended(long userId, long alarmId) {
        inFlight.computeIfPresent(new Owner(userId, alarmId), (key, count) -> count == 1 ? null : count - 1);
    }

    boolean inFlight(long alarmId) {
        return inFlight.keySet().stream().anyMatch(key -> key.alarmId() == alarmId);
    }

    /** Whether a firing of this user's alarm is being got going. */
    boolean inFlight(long userId, long alarmId) {
        return inFlight.containsKey(new Owner(userId, alarmId));
    }

    /** Its owner stopped it, switched it off or deleted it. A snooze then waiting is still to be cancelled. */
    void callOff(long userId, long alarmId, Instant at) {
        record(calledOff, new Owner(userId, alarmId), at);
        record(cancelsOwed, new Owner(userId, alarmId), at);
    }

    /** Its owner cancelled its snooze, which says nothing about the alarm's own firings. */
    void callOffSnooze(long userId, long alarmId, Instant at) {
        record(snoozesCalledOff, new Owner(userId, alarmId), at);
        record(cancelsOwed, new Owner(userId, alarmId), at);
    }

    /**
     * Whether what was asked for then has since been called off.
     *
     * @param snooze whether it is a snooze
     * @param asked when a firing fell due, or a snooze was set
     */
    boolean calledOff(long userId, long alarmId, boolean snooze, Instant asked) {
        Owner owner = new Owner(userId, alarmId);
        return covers(calledOff.get(owner), asked) || snooze && covers(snoozesCalledOff.get(owner), asked);
    }

    /** Whether a call-off made then reaches what was asked for then. */
    static boolean covers(Instant calledOff, Instant asked) {
        return calledOff != null && !calledOff.isBefore(asked);
    }

    /** The snoozes still to be cancelled, each with the time by which one must have been set to be among them. */
    Map<Owner, Instant> cancelsOwed() {
        return Map.copyOf(cancelsOwed);
    }

    /** The snooze called off then has been cancelled. */
    void cancelled(long userId, long alarmId, Instant calledOffAt) {
        cancelsOwed.computeIfPresent(new Owner(userId, alarmId),
            (key, at) -> at.isAfter(calledOffAt) ? at : null);
    }

    /** A firing due then has been handed to the engine. */
    void rang(long userId, long alarmId, Instant due) {
        record(rang, new Owner(userId, alarmId), due);
    }

    /** Whether a firing that fell due after then has been handed to the engine: a late stop must leave it be. */
    boolean rangSince(long userId, long alarmId, Instant since) {
        Instant due = rang.get(new Owner(userId, alarmId));
        return due != null && due.isAfter(since);
    }

    /** Keeps the latest, and drops what is too old to matter. */
    private void record(Map<Owner, Instant> times, Owner owner, Instant at) {
        Instant old = at.minus(KEPT);
        for (Map<Owner, Instant> kept : List.of(calledOff, snoozesCalledOff, cancelsOwed, rang)) {
            kept.values().removeIf(then -> then.isBefore(old));
        }
        times.merge(owner, at, (before, now) -> now.isAfter(before) ? now : before);
    }

    void owe(long alarmId, Instant due) {
        owed.put(alarmId, due);
    }

    void paid(long alarmId) {
        owed.remove(alarmId);
    }

    /** The due time of a firing whose one-off is still to be switched off. */
    Optional<Instant> owed(long alarmId) {
        return Optional.ofNullable(owed.get(alarmId));
    }
}
