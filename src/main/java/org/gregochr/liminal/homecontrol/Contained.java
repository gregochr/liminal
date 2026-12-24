package org.gregochr.liminal.homecontrol;

import org.slf4j.Logger;

import java.util.concurrent.Callable;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;

/**
 * Runs a piece of work so that whatever it throws, an error included, is logged and goes no further: a follower must
 * outlive a failing listener or connection. An interrupt the work kept stays kept.
 */
public final class Contained {

    private Contained() {
    }

    /**
     * Runs the work on this thread.
     *
     * @param work what to run
     * @param log where a failure is reported
     * @param failure the message to report it with
     * @return what the work returned, or null if it failed
     */
    public static <T> T call(Callable<T> work, Logger log, String failure) {
        FutureTask<T> task = new FutureTask<>(work);
        task.run();
        if (task.state() == Future.State.FAILED) {
            log.error(failure, task.exceptionNow());
            return null;
        }
        return task.resultNow();
    }
}
