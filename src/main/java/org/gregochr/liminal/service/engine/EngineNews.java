package org.gregochr.liminal.service.engine;

/** Hears from the engine what the screens should know. No method blocks. */
public interface EngineNews {

    /** Something about a user's sessions has changed. */
    void changed(long userId);

    /** A sleep's music could not be started. */
    void sleepFailed(long userId, String reason);

    /** A wake's music could not be started. */
    void wakeFailed(long userId, long alarmId, String reason);
}
