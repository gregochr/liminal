package org.gregochr.liminal.homecontrol;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;

/**
 * Follows one service's {@code GET /v1/events} on a virtual thread of its own, and holds the latest state of every
 * resource. It resumes with {@code Last-Event-ID} and replaces its state on a snapshot. It reconnects after 45 s of
 * nothing, headers included (the service sends a heartbeat every 15 s, and a resumed stream that missed nothing may say
 * nothing before the first one), with a wait that doubles from 1 s to 30 s. A heartbeat is a comment whose first word
 * is {@code heartbeat}, with or without a space after the colon; anything after the word is ignored. A service that is
 * down only means an empty state and {@link #connected()} false; starting never blocks and never fails for it.
 *
 * <p>Its state is for showing progress. It is never used to decide what became of a command.
 */
public final class HomeControlEvents implements AutoCloseable {

    static final Duration SILENCE = Duration.ofSeconds(45);
    static final Duration FIRST_WAIT = Duration.ofSeconds(1);
    static final Duration LONGEST_WAIT = Duration.ofSeconds(30);
    static final Duration HEALTHY_AFTER = Duration.ofSeconds(60);

    private static final Logger LOG = LoggerFactory.getLogger(HomeControlEvents.class);
    private static final String HEARTBEAT = "heartbeat";
    private static final Duration JOIN_TIMEOUT = Duration.ofSeconds(5);
    private static final int LARGEST_EVENT = 1_048_576;

    private final String name;
    private final URI events;
    private final Clock clock;
    private final Pause pause;
    private final IdleTimer timer;
    private final EventMirror mirror;
    private final HttpClient client;
    private final StopSignal stop = new StopSignal();
    private final Object lock = new Object();
    private volatile boolean connected;
    private InputStream body;
    private Thread thread;
    private Duration nextWait = FIRST_WAIT;

    /**
     * A follower in real time.
     *
     * @param name the service's name, for the log and the thread
     * @param baseUrl the service's address
     * @param listener what hears the events
     * @return the follower, not yet started
     */
    public static HomeControlEvents create(String name, URI baseUrl, HomeControlListener listener) {
        return new HomeControlEvents(name, baseUrl, listener, Clock.systemUTC(), Pause.realTime(),
            IdleTimer.realTime());
    }

    HomeControlEvents(String name, URI baseUrl, HomeControlListener listener, Clock clock, Pause pause,
            IdleTimer timer) {
        this.name = name;
        this.events = URI.create(baseUrl.toString().replaceAll("/$", "") + "/v1/events");
        this.clock = clock;
        this.pause = pause;
        this.timer = timer;
        this.mirror = new EventMirror(listener);
        this.client = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Timeouts.DEFAULT.connect())
            .build();
    }

    /** Starts following. */
    public void start() {
        synchronized (lock) {
            if (thread != null) {
                throw new IllegalStateException("The " + name + " follower was already started");
            }
            thread = Thread.ofVirtual().name("home-control-" + name).start(this::run);
        }
    }

    /**
     * The latest states and the run they came from, as one value.
     *
     * @return what is held; no epoch and no resources before the first snapshot
     */
    public FollowedState view() {
        return mirror.view();
    }

    /**
     * Whether a stream is open and the state is current: after a snapshot, or, on a resumed stream, once the service
     * has sent a snapshot, a replayed event or a heartbeat.
     *
     * @return false while the service cannot be followed
     */
    public boolean connected() {
        return connected;
    }

    /** Stops following: ends the connection, wakes the thread and waits for it. */
    @Override
    public void close() {
        stop.stop();
        Thread stopping;
        synchronized (lock) {
            stopping = thread;
            closeBody();
        }
        if (stopping != null) {
            stopping.interrupt();
            try {
                stopping.join(JOIN_TIMEOUT);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        client.shutdownNow();
        timer.close();
    }

    /** Whether the follower's thread is still running. */
    boolean running() {
        synchronized (lock) {
            return thread != null && thread.isAlive();
        }
    }

    private void run() {
        boolean down = false;
        while (!stop.stopped()) {
            Instant opened =
                Contained.call(this::connect, LOG, "The " + name + " event stream could not be followed");
            if (stop.stopped()) {
                return;
            }
            if (opened != null) {
                down = false;
                if (!clock.instant().isBefore(opened.plus(HEALTHY_AFTER))) {
                    nextWait = FIRST_WAIT;
                }
            }
            if (!down) {
                down = true;
                LOG.warn("The {} event stream is down", name);
            }
            try {
                pause.await(stop, nextWait);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            Duration doubled = nextWait.multipliedBy(2);
            nextWait = doubled.compareTo(LONGEST_WAIT) > 0 ? LONGEST_WAIT : doubled;
        }
    }

    /** One connection, until it ends; returns when it became current, or null if it never did. */
    private Instant connect() {
        String resumeFrom = mirror.lastEventId();
        try {
            HttpRequest.Builder request = HttpRequest.newBuilder(events)
                .header("Accept", "text/event-stream")
                .header("X-Client-Id", HomeControlHttp.CLIENT_ID)
                .GET();
            if (resumeFrom != null) {
                request.header("Last-Event-ID", resumeFrom);
            }
            return follow(answered(request.build()), resumeFrom != null);
        } catch (IOException | ExecutionException | CancellationException e) {
            LOG.debug("The {} event stream failed: {}", name, e.getClass().getSimpleName());
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } finally {
            connected = false;
        }
    }

    /** The answer's headers, waited for as long as silence is allowed: a quiet stream sends none until it speaks. */
    private HttpResponse<InputStream> answered(HttpRequest request) throws InterruptedException, ExecutionException {
        CompletableFuture<HttpResponse<InputStream>> answer =
            client.sendAsync(request, HttpResponse.BodyHandlers.ofInputStream());
        Runnable silence = timer.schedule(SILENCE, () -> answer.cancel(true));
        try {
            return answer.get();
        } catch (InterruptedException e) {
            answer.cancel(true);
            throw e;
        } finally {
            silence.run();
        }
    }

    private Instant follow(HttpResponse<InputStream> response, boolean resumed) throws IOException {
        try (InputStream stream = response.body()) {
            return follow(response, stream, resumed);
        }
    }

    private Instant follow(HttpResponse<InputStream> response, InputStream stream, boolean resumed) {
        boolean isStream = response.headers().firstValue("Content-Type")
            .map(type -> type.startsWith("text/event-stream")).orElse(false);
        if (response.statusCode() != 200 || !isStream) {
            LOG.debug("The {} event stream was answered with {}", name, response.statusCode());
            return null;
        }
        synchronized (lock) {
            if (stop.stopped()) {
                return null;
            }
            body = stream;
        }
        Connection connection = new Connection(stream, resumed);
        try {
            connection.read();
        } catch (IOException e) {
            LOG.debug("The {} event stream broke: {}", name, e.getClass().getSimpleName());
        } finally {
            synchronized (lock) {
                body = null;
            }
        }
        return connection.current;
    }

    private void closeBody() {
        if (body != null) {
            close(body);
        }
    }

    private void close(InputStream stream) {
        try {
            stream.close();
        } catch (IOException e) {
            LOG.debug("Closing the {} event stream failed: {}", name, e.getClass().getSimpleName());
        }
    }

    /** The reading of one stream's lines. */
    private final class Connection {

        private final InputStream stream;
        private final boolean resumed;
        private final StringBuilder data = new StringBuilder();
        private boolean opening;
        private String id;
        private Instant current;
        private Runnable idle;

        Connection(InputStream stream, boolean resumed) {
            this.stream = stream;
            this.resumed = resumed;
            this.opening = !resumed;
        }

        private void becameCurrent() {
            if (current == null) {
                current = clock.instant();
                connected = true;
            }
        }

        void read() throws IOException {
            watch();
            try (Reader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                BoundedLines lines = new BoundedLines(reader, LARGEST_EVENT);
                String line = lines.next();
                while (line != null && accept(line)) {
                    line = lines.next();
                }
            } catch (BoundedLines.TooLong e) {
                mirror.broken();
                throw e;
            } finally {
                idle.run();
            }
        }

        private void watch() {
            idle = timer.schedule(SILENCE, () -> close(stream));
        }

        /** Takes one line; false ends the connection. */
        private boolean accept(String line) {
            idle.run();
            watch();
            if (line.isEmpty()) {
                return dispatch();
            }
            if (line.startsWith("data:")) {
                if (data.length() + line.length() > LARGEST_EVENT) {
                    return mirror.broken();
                }
                data.append(value(line, "data:")).append('\n');
            } else if (line.startsWith("id:")) {
                id = value(line, "id:");
            } else if (resumed && data.isEmpty() && isHeartbeat(line)) {
                // Anything replayed is queued ahead of the first heartbeat, so nothing was missed.
                becameCurrent();
            }
            return true;
        }

        private boolean isHeartbeat(String line) {
            if (!line.startsWith(":")) {
                return false;
            }
            String comment = value(line, ":");
            return comment.equals(HEARTBEAT) || comment.startsWith(HEARTBEAT + " ");
        }

        private String value(String line, String field) {
            String value = line.substring(field.length());
            return value.startsWith(" ") ? value.substring(1) : value;
        }

        private boolean dispatch() {
            if (data.isEmpty()) {
                return true;
            }
            boolean trusted = mirror.apply(id, data.toString(), opening, this::becameCurrent);
            data.setLength(0);
            opening = false;
            return trusted;
        }
    }
}
