package org.gregochr.liminal.homecontrol;

import java.time.Duration;

/** How this package waits, so that tests decide how time passes. */
@FunctionalInterface
public interface Pause {

    /**
     * Waits the delay out, or until the signal stops it.
     *
     * @param stop the signal
     * @param delay how long
     * @throws InterruptedException if the thread is interrupted
     */
    void await(StopSignal stop, Duration delay) throws InterruptedException;

    /** Waits in real time. */
    static Pause realTime() {
        return StopSignal::await;
    }
}
