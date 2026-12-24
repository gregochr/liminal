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

    private final Map<Long, Integer> inFlight = new ConcurrentHashMap<>();
    private final Map<Long, Instant> stopped = new ConcurrentHashMap<>();
    private final Map<Long, Instant> owed = new ConcurrentHashMap<>();

    void began(long alarmId) {
        inFlight.merge(alarmId, 1, Integer::sum);
    }

    void ended(long alarmId) {
        inFlight.computeIfPresent(alarmId, (id, count) -> count == 1 ? null : count - 1);
    }

    boolean inFlight(long alarmId) {
        return inFlight.containsKey(alarmId);
    }

    void stopped(long alarmId, Instant at) {
        stopped.put(alarmId, at);
    }

    /** Whether the alarm was stopped at or after the time a firing was due. */
    boolean stoppedSince(long alarmId, Instant due) {
        Instant at = stopped.get(alarmId);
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
