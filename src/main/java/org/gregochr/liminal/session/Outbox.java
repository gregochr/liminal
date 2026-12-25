package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.Contained;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayDeque;
import java.util.Queue;
import java.util.concurrent.Executors;

/**
 * Work done in order on a thread of its own, so that saving and telling the screens never hold up, or are held up by,
 * the music.
 */
final class Outbox {

    private static final Logger LOG = LoggerFactory.getLogger(Outbox.class);

    private final Spawner spawner;
    private final String name;
    private final Queue<Runnable> queue = new ArrayDeque<>();
    private boolean draining;

    Outbox(Spawner spawner, String name) {
        this.spawner = spawner;
        this.name = name;
    }

    /**
     * Queues the work.
     *
     * @return false if no thread could be had for it, so that it waits for the next that is added
     */
    boolean add(Runnable work) {
        synchronized (queue) {
            queue.add(work);
            if (draining) {
                return true;
            }
            draining = true;
        }
        if (!Spawner.tryStart(spawner, name, this::drain)) {
            // What is queued goes with the next that is added.
            synchronized (queue) {
                draining = false;
            }
            return false;
        }
        return true;
    }

    private void drain() {
        for (Runnable work = next(); work != null; work = next()) {
            Contained.call(Executors.callable(work), LOG, "Work for " + name + " failed");
        }
    }

    private Runnable next() {
        synchronized (queue) {
            Runnable work = queue.poll();
            draining = work != null;
            return work;
        }
    }
}
