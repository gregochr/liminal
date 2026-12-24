package org.gregochr.liminal.service.engine;

import org.gregochr.liminal.session.StopOutcome;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * What the rest of the app needs of the sleep and wake engine. No method waits for a service: what takes time is
 * answered by a future.
 */
public interface Engine {

    /**
     * An alarm has fired. Whether it should ring at all is the caller's to decide.
     *
     * @param alarmId the alarm
     * @param userId whose it is
     * @param due when it was due, which for a firing slept through is in the past
     * @return completes once the firing is saved, cancelled or given up, and never merely because of a shutdown, so
     *     that a firing cut short by one is fired again after the restart
     */
    CompletableFuture<Void> fire(long alarmId, long userId, Instant due);

    /**
     * Stops an alarm's wake, one still being got going included. Takes only memory: it may be called under a lock.
     *
     * @param alarmId the alarm
     * @return what it came to
     */
    CompletableFuture<StopOutcome> stopWake(long alarmId);

    /** Starts a sleep now. */
    void startSleep(SleepOrder order);

    /**
     * Stops a user's sleep.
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
}
