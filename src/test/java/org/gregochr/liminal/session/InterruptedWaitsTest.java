package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.Pause;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/** A wait that a shutdown interrupts gives up, and the thread stays interrupted. */
class InterruptedWaitsTest {

    private static final Pause INTERRUPTED = (signal, delay) -> {
        throw new InterruptedException();
    };

    @AfterEach
    void clearInterrupt() {
        Thread.interrupted();
    }

    @Test
    void aSaveWaitingToBeTriedAgainIsNotTriedAfterAnInterrupt() {
        AtomicInteger attempts = new AtomicInteger();
        SessionPorts ports = new SessionPorts(null, null, null, Clock.systemUTC(), () -> 0, INTERRUPTED,
            (name, work) -> work.run());
        Saver saver = new Saver(ports, "saves", () -> {
            attempts.incrementAndGet();
            throw new IllegalStateException("the database is down");
        });

        saver.save();

        assertThat(attempts).hasValue(1);
        assertThat(Thread.currentThread().isInterrupted()).isTrue();
    }

    @Test
    void aReadWaitedForIsNotAnsweredByAnInterrupt() {
        StoreRead<String> read = StoreRead.start((name, work) -> { }, "read", () -> "never run",
            LoggerFactory.getLogger(InterruptedWaitsTest.class), "not read");

        assertThat(read.await(INTERRUPTED, StoreRead.BOUND)).isFalse();

        assertThat(Thread.currentThread().isInterrupted()).isTrue();
        assertThat(read.answer()).isNull();
    }

    @Test
    void savedSessionsAreNotReadAgainAfterAnInterruptWhileWaitingToRetry() {
        MemoryStore store = new MemoryStore();
        store.failures = 1;
        // The read, run on this thread, has answered by the time it is waited for; only the wait to retry is cut off.
        Pause cutOff = (signal, delay) -> {
            if (!signal.stopped()) {
                throw new InterruptedException();
            }
        };
        SessionPorts ports = new SessionPorts(null, null, null, Clock.systemUTC(), () -> 0, cutOff,
            (name, work) -> work.run());
        AtomicInteger allRead = new AtomicInteger();

        new SavedSessions(new SessionContext(ports, null, null, store))
            .takeUp(record -> { }, allRead::incrementAndGet, () -> false);

        assertThat(allRead).hasValue(0);
        assertThat(Thread.currentThread().isInterrupted()).isTrue();
    }
}
