package org.gregochr.liminal.service.alarm;

import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * What is remembered about firings for as long as the app runs: which are being got going, which alarms have been
 * stopped and when, and which one-offs have had their firing but could not yet be switched off. Read and written under
 * the alarm's lock.
 */
@Component
public class FiringLedger {

    private final Map<Stopper, Integer> inFlight = new ConcurrentHashMap<>();
    private final Map<Stopper, Instant> stopped = new ConcurrentHashMap<>();
    private final Map<Long, Instant> owed = new ConcurrentHashMap<>();

    /** Whose alarm: one user's stop says nothing about another's. */
    private record Stopper(long userId, long alarmId) {
    }

    void began(long userId, long alarmId) {
        inFlight.merge(new Stopper(userId, alarmId), 1, Integer::sum);
    }

    void ended(long userId, long alarmId) {
        inFlight.computeIfPresent(new Stopper(userId, alarmId), (key, count) -> count == 1 ? null : count - 1);
    }

    boolean inFlight(long alarmId) {
        return inFlight.keySet().stream().anyMatch(key -> key.alarmId() == alarmId);
    }

    /** Whether a firing of this user's alarm is being got going. */
    boolean inFlight(long userId, long alarmId) {
        return inFlight.containsKey(new Stopper(userId, alarmId));
    }

    void stopped(long userId, long alarmId, Instant at) {
        stopped.put(new Stopper(userId, alarmId), at);
    }

    /** Whether its owner stopped the alarm at or after the time a firing was due. */
    boolean stoppedSince(long userId, long alarmId, Instant due) {
        Instant at = stopped.get(new Stopper(userId, alarmId));
        return at != null && !at.isBefore(due);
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
