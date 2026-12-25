package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.Contained;
import org.gregochr.liminal.homecontrol.StopSignal;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Writes one session, on a thread of its own and in order. Every change is written: what could not be is tried
 * again, the newest state only, until it is written or liminal stops.
 */
final class Saver {

    private static final Logger LOG = LoggerFactory.getLogger(Saver.class);

    private final SessionPorts ports;
    private final Runnable write;
    private final Outbox queue;
    private final AtomicBoolean due = new AtomicBoolean();
    private final StopSignal closing = new StopSignal();

    Saver(SessionPorts ports, String name, Runnable write) {
        this.ports = ports;
        this.write = write;
        this.queue = new Outbox(ports.spawner(), name);
    }

    void save() {
        if (!closing.stopped()) {
            due.set(true);
            queue.add(this::flush);
        }
    }

    /** liminal is stopping: nothing more is queued, and what is queued is tried once. */
    void close() {
        closing.stop();
    }

    /**
     * Writes a new session.
     *
     * @param deadline until when a session that insists on being saved first is waited for
     * @param insist whether whoever waits goes on waiting after a failure
     * @param late run if the deadline passes with it still unwritten
     * @return signalled once it is written, or no longer waited for
     */
    StopSignal first(Instant deadline, boolean insist, Runnable late) {
        StopSignal done = new StopSignal();
        due.set(true);
        boolean started = queue.add(() -> {
            due.set(false);
            boolean written = attempt();
            if (!written && !insist) {
                done.stop();
            }
            while (!written && ports.now().isBefore(deadline) && rest(done)) {
                written = attempt();
            }
            if (!written && !closing.stopped()) {
                late.run();
            }
            done.stop();
            if (!written) {
                due.set(true);
                flush();
            }
        });
        if (!started) {
            // It is written with the next change. Until then it is unsaved, and whoever waits to hear is told.
            late.run();
        }
        return done;
    }

    private void flush() {
        while (due.getAndSet(false) && !attempt()) {
            due.set(true);
            if (!rest(closing)) {
                return;
            }
        }
    }

    /** Waits before trying again; false when nothing more is to be tried. */
    private boolean rest(StopSignal signal) {
        try {
            ports.pause().await(signal.stopped() ? closing : signal, Fade.RETRY);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
        return !closing.stopped();
    }

    private boolean attempt() {
        return Boolean.TRUE.equals(Contained.call(Executors.callable(write, Boolean.TRUE), LOG,
            "A session could not be saved; it is tried again"));
    }
}
