package org.gregochr.liminal.session;

/** Hears how sessions go, for the screens. Each method may fail; the engine carries on. */
public interface SessionObserver {

    /** A session has started. */
    default void started(SessionView view) {
    }

    /** A session's volume or fade changed. */
    default void progress(SessionView view) {
    }

    /** A session's music could not be started. */
    default void failed(SessionView view, String reason) {
    }

    /** A session is over, however it ended. */
    default void ended(SessionView view) {
    }
}
