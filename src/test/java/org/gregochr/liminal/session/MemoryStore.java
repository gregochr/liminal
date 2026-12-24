package org.gregochr.liminal.session;

import org.gregochr.liminal.model.SavedSession;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** A store in memory, which keeps what a database would, and can be made to fail. */
final class MemoryStore implements SessionStore {

    final Map<String, SavedSession> saved = new LinkedHashMap<>();

    /** How many calls are still to fail. */
    int failures;

    volatile Runnable before = () -> { };

    @Override
    public synchronized boolean add(SavedSession session) {
        check();
        return saved.putIfAbsent(session.getSessionKey(), session.toBuilder().build()) == null;
    }

    @Override
    public synchronized void update(SavedSession session) {
        check();
        saved.put(session.getSessionKey(), session.toBuilder().build());
    }

    @Override
    public synchronized boolean exists(String sessionKey) {
        check();
        return saved.containsKey(sessionKey);
    }

    @Override
    public synchronized List<SavedSession> openOrEndedSince(Instant since) {
        check();
        List<SavedSession> found = new ArrayList<>(saved.values().stream()
            .filter(session -> session.getEndedAt() == null || session.getEndedAt().isAfter(since))
            .map(session -> session.toBuilder().build()).toList());
        found.sort(Comparator.comparing(SavedSession::getStartedAt));
        return found;
    }

    @Override
    public synchronized void deleteEndedBefore(Instant cutOff) {
        check();
        saved.values().removeIf(session -> session.getEndedAt() != null && session.getEndedAt().isBefore(cutOff));
    }

    synchronized SavedSession get(String sessionKey) {
        return saved.get(sessionKey);
    }

    private void check() {
        before.run();
        if (failures > 0) {
            failures--;
            throw new IllegalStateException("database down");
        }
    }
}
