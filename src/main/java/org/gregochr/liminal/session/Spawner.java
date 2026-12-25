package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.Contained;
import org.slf4j.LoggerFactory;

import java.util.concurrent.Executors;

/** Starts a session's work on its own thread. */
@FunctionalInterface
public interface Spawner {

    /** Starts the work. */
    void spawn(String name, Runnable work);

    /**
     * Starts the work if a thread can be had for it. A refusal, an error included, is logged and goes no further.
     *
     * @return false if the work will not run
     */
    static boolean tryStart(Spawner spawner, String name, Runnable work) {
        return Contained.call(Executors.callable(() -> spawner.spawn(name, work), Boolean.TRUE),
            LoggerFactory.getLogger(Spawner.class), "A thread could not be started: " + name) != null;
    }

    /** A virtual thread for each piece of work. */
    static Spawner virtualThreads() {
        return (name, work) -> Thread.ofVirtual().name(name).start(work);
    }
}
