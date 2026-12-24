package org.gregochr.liminal.homecontrol;

import java.time.Duration;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Runs a task after a delay unless it is cancelled, for noticing a silent stream. */
interface IdleTimer {

    /**
     * Schedules a task.
     *
     * @param delay how long from now
     * @param task what to run
     * @return cancels the task
     */
    Runnable schedule(Duration delay, Runnable task);

    /** Releases the timer's thread. */
    void close();

    /** A timer in real time, on a daemon thread. */
    static IdleTimer realTime() {
        ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(1,
            Thread.ofPlatform().daemon().name("home-control-idle").factory());
        executor.setRemoveOnCancelPolicy(true);
        return new IdleTimer() {
            @Override
            public Runnable schedule(Duration delay, Runnable task) {
                ScheduledFuture<?> future = executor.schedule(task, delay.toNanos(), TimeUnit.NANOSECONDS);
                return () -> future.cancel(false);
            }

            @Override
            public void close() {
                executor.shutdownNow();
            }
        };
    }
}
