package org.gregochr.liminal.service.engine;

import org.gregochr.liminal.session.StopOutcome;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * What the rest of the app needs of the sleep and wake engine. No method waits for a service or the database: what
 * takes time is answered by a future.
 *
 * <p>Until what was saved has been read back ({@link #loaded()}) the engine does not know what is playing. A stop
 * asked for in that time is remembered and carried out once loading is done; it is never answered
 * {@code NO_SESSION}.
 */
public interface Engine {

    /** Whether what was saved has been read back, so that {@link #sessions} is the whole truth. */
    boolean loaded();

    /**
     * An alarm has fired. Whether it should ring at all is the caller's to decide.
     *
     * @param alarmId the alarm
     * @param userId whose it is
     * @param due when it was due, which for a firing slept through is in the past; a one-off is only to be switched
     *     off for a firing if its date and time are not later than this
     * @return what became of the firing. It is left incomplete by a shutdown, so that a firing cut short by one is
     *     fired again after the restart, and a second call for a firing still being got going shares its answer
     */
    CompletableFuture<FiringResult> fire(long alarmId, long userId, Instant due);

    /**
     * Stops a user's wake for an alarm, one still being got going included. Another user's wake is not touched. Takes
     * only memory: it is called before the database is asked anything, and under a lock.
     *
     * @param userId the user asking
     * @param alarmId the alarm
     * @return what it came to
     */
    CompletableFuture<StopOutcome> stopWake(long userId, long alarmId);

    /** Starts a sleep now. */
    void startSleep(SleepOrder order);

    /**
     * Stops a user's sleep. Takes only memory.
     *
     * @param userId the user
     * @return what it came to
     */
    CompletableFuture<StopOutcome> stopSleep(long userId);

    /**
     * A user's sessions: those running, a firing still being got going (as starting), and those ended but still able
     * to be stopped.
     *
     * @param userId the user
     * @return the sessions
     */
    List<EngineSession> sessions(long userId);

    /** Takes up what was saved. Called once, at start-up, before anything has been heard from a service. */
    void resume();

    /** Ends everything without sending or saving anything more. */
    void shutdown();

    /** The rooms and lights of a user's that a stop gave up on: {@code sonos:<room>} and {@code hue:<path>}. */
    List<String> unstopped(long userId);
}
