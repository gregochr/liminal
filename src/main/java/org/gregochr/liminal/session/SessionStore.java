package org.gregochr.liminal.session;

import org.gregochr.liminal.model.SavedSession;

import java.time.Instant;
import java.util.List;

/** Where sessions are kept. Each method is its own transaction, and may throw if the database cannot be reached. */
public interface SessionStore {

    /**
     * Saves a new session and, for a wake, disables its alarm if that rings once only, in one transaction.
     *
     * @param session the session
     * @return false if it is already saved
     */
    boolean add(SavedSession session);

    /** Saves what has become of a session; one that was never added is added. */
    void update(SavedSession session);

    /** Whether a session of this name is saved. */
    boolean exists(String sessionKey);

    /** The sessions not yet over, and those over since then, the oldest first. */
    List<SavedSession> openOrEndedSince(Instant since);

    /**
     * Deletes the sessions that ended before a time.
     *
     * @param before the time
     */
    void deleteEndedBefore(Instant before);
}
