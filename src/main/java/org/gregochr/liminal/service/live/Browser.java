package org.gregochr.liminal.service.live;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * One open event stream with a thread of its own, the only one that writes to it. A state is built when it is about to
 * be sent, so it is never stale and never out of order; many changes while one is on the way make one more.
 */
@Slf4j
class Browser implements Runnable {

    /** How many things may wait for a browser before it is given up. */
    static final int BACKLOG = 32;

    /** How long one send may take before the browser is taken to be gone. */
    static final Duration STUCK = Duration.ofSeconds(20);

    private record Message(String name, String json) {
    }

    private static final Message STATE = new Message("state", null);
    private static final Message HEARTBEAT = new Message("heartbeat", null);
    private static final Message END = new Message("end", null);

    private final long userId;
    private final Sink sink;
    private final StateAssembler assembler;
    private final ObjectMapper json;
    private final Clock clock;
    private final BlockingQueue<Message> waiting = new LinkedBlockingQueue<>(BACKLOG);
    private final AtomicBoolean stateWaiting = new AtomicBoolean();
    private volatile Instant sendingSince;
    private volatile boolean gone;
    private LiveState last;
    private String lastSent;

    Browser(long userId, Sink sink, StateAssembler assembler, ObjectMapper json, Clock clock) {
        this.userId = userId;
        this.sink = sink;
        this.assembler = assembler;
        this.json = json;
        this.clock = clock;
    }

    long userId() {
        return userId;
    }

    /** Says the picture may have changed. Never blocks; false means the browser is to be given up. */
    boolean changed() {
        return !stateWaiting.compareAndSet(false, true) ? healthy() : offer(STATE);
    }

    /** Queues an event. Never blocks; false means the browser is to be given up. */
    boolean send(String name, String body) {
        return offer(new Message(name, body));
    }

    boolean heartbeat() {
        return offer(HEARTBEAT);
    }

    private boolean offer(Message message) {
        return waiting.offer(message) && healthy();
    }

    private boolean healthy() {
        Instant since = sendingSince;
        return since == null || clock.instant().isBefore(since.plus(STUCK));
    }

    /** Has the writer finish and close the stream. */
    void end() {
        gone = true;
        waiting.clear();
        // Wakes a writer that is waiting. With no room there is something for it to take, and it sees it has gone.
        boolean woken = waiting.offer(END);
        log.debug("A browser's stream is ending — woken={}", woken);
    }

    @Override
    public void run() {
        try {
            while (!gone) {
                write(waiting.take());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException | IllegalStateException e) {
            log.debug("A browser has gone — userId={}: {}", userId, e.getClass().getSimpleName());
        } finally {
            gone = true;
            sink.close();
        }
    }

    /** Whether the writer has finished, or been told to. */
    boolean gone() {
        return gone;
    }

    private void write(Message message) throws IOException {
        if (message == STATE) {
            state();
        } else if (message == HEARTBEAT) {
            timed(sink::heartbeat);
        } else if (message != END) {
            timed(() -> sink.event(message.name(), message.json()));
        }
    }

    private void state() throws IOException {
        // Cleared before the picture is built, so that a change made meanwhile asks for another.
        stateWaiting.set(false);
        String body;
        try {
            last = assembler.build(userId, last);
            body = json.writeValueAsString(last);
        } catch (JsonProcessingException | RuntimeException e) {
            log.error("The state could not be built — userId={}: {}", userId, e.getClass().getSimpleName());
            return;
        }
        if (!body.equals(lastSent)) {
            timed(() -> sink.event("state", body));
            lastSent = body;
        }
    }

    private interface Write {
        void write() throws IOException;
    }

    private void timed(Write write) throws IOException {
        sendingSince = clock.instant();
        try {
            write.write();
        } finally {
            sendingSince = null;
        }
    }
}
