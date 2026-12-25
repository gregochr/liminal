package org.gregochr.liminal.service.engine;

import org.gregochr.liminal.service.UserNews;

/** Hears from the engine what the screens should know. No method blocks. */
public interface EngineNews extends UserNews {

    /** A session in memory has moved on: the screens are sent it, and nothing stored need be read again. */
    void moved(long userId);

    /** A sleep's music could not be started. */
    void sleepFailed(long userId, String reason);

    /** A wake's music could not be started. */
    void wakeFailed(long userId, long alarmId, String reason);
}
