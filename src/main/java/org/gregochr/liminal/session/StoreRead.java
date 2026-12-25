package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.Contained;
import org.gregochr.liminal.homecontrol.Pause;
import org.gregochr.liminal.homecontrol.StopSignal;
import org.slf4j.Logger;

import java.time.Duration;
import java.util.concurrent.Callable;

/**
 * One call of the database whose answer is wanted, on a thread of its own: one that hangs, rather than fails, holds up
 * nothing. Whoever asked waits a short while, and may wait for the same one again, so that no more are started while
 * it is out. Nobody else ever sees its answer.
 */
final class StoreRead<T> {

    /** How long an answer is waited for before the read counts as failed. */
    static final Duration BOUND = Duration.ofSeconds(5);

    private final StopSignal answered = new StopSignal();

    private volatile T answer;

    static <T> StoreRead<T> start(Spawner spawner, String name, Callable<T> read, Logger log, String failure) {
        StoreRead<T> asked = new StoreRead<>();
        Runnable ask = () -> {
            asked.answer = Contained.call(read, log, failure);
            asked.answered.stop();
        };
        if (!Spawner.tryStart(spawner, name, ask)) {
            // A read with no thread has failed, and is known to have.
            asked.answered.stop();
        }
        return asked;
    }

    /**
     * Waits for the answer for no longer than this. An interrupt, which only a shutdown sends, is kept.
     *
     * @return whether it has answered
     */
    boolean await(Pause pause, Duration delay) {
        try {
            pause.await(answered, delay);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return answered.stopped();
    }

    /** What it found; null if it failed, or has not answered. */
    T answer() {
        return answer;
    }

    /** Waits the bound for the answer: null if the read failed or hung. */
    T within(Pause pause) {
        await(pause, BOUND);
        return answer;
    }
}
