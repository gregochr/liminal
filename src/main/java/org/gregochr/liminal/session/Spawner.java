package org.gregochr.liminal.session;

/** Starts a session's work on its own thread. */
@FunctionalInterface
public interface Spawner {

    /** Starts the work. */
    void spawn(String name, Runnable work);

    /** A virtual thread for each piece of work. */
    static Spawner virtualThreads() {
        return (name, work) -> Thread.ofVirtual().name(name).start(work);
    }
}
