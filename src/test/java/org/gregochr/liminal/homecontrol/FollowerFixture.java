package org.gregochr.liminal.homecontrol;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;

/** A follower against a fake stream. Its waits and its silence timer are held by the test: a wait ends when the test
 * releases it, and silence is declared by firing the timer the follower armed. */
abstract class FollowerFixture {

    static final String EPOCH = "00000000-0000-4000-8000-000000000001";

    static final String NEXT_EPOCH = "00000000-0000-4000-8000-000000000002";

    final MutableClock clock = new MutableClock();

    final BlockingQueue<Duration> waits = new LinkedBlockingQueue<>();

    final Semaphore release = new Semaphore(0);

    final Timer timer = new Timer();

    final Heard heard = new Heard();

    FakeService service;

    HomeControlEvents follower;

    /** The silence timer: it remembers what was armed last. */
    static final class Timer implements IdleTimer {

        volatile Runnable task;
        volatile Duration delay;
        volatile boolean closed;
        final BlockingQueue<Integer> armed = new LinkedBlockingQueue<>();
        final AtomicInteger scheduled = new AtomicInteger();
        final AtomicInteger cancelled = new AtomicInteger();
        volatile int failOnArming;
        volatile Runnable onCancel = () -> { };

        @Override
        public Runnable schedule(Duration after, Runnable armedTask) {
            delay = after;
            task = armedTask;
            int count = scheduled.incrementAndGet();
            armed.add(count);
            if (count == failOnArming) {
                throw new AssertionError("connection");
            }
            return () -> {
                cancelled.incrementAndGet();
                onCancel.run();
            };
        }

        void awaitArmed(int count) throws InterruptedException {
            Integer last = 0;
            while (last != null && last < count) {
                last = armed.poll(FakeService.PATIENCE_SECONDS, TimeUnit.SECONDS);
            }
            assertThat(last).as("the silence timer was armed %d times", count).isEqualTo(count);
        }

        void fire() {
            task.run();
        }

        @Override
        public void close() {
            closed = true;
        }
    }

    /** What the follower told, as short lines. */
    static final class Heard implements HomeControlListener {

        final BlockingQueue<String> lines = new LinkedBlockingQueue<>();
        volatile Runnable fail;
        final BlockingQueue<Boolean> connectedAtSnapshot = new LinkedBlockingQueue<>();
        volatile BooleanSupplier connected = () -> false;

        @Override
        public void onSnapshot(Map<String, ResourceState> resources) {
            connectedAtSnapshot.add(connected.getAsBoolean());
            say("snapshot " + resources.keySet().stream().sorted().toList());
        }

        @Override
        public void onState(String resource, ResourceState state) {
            say("state " + resource + " " + state.reported().volume());
        }

        @Override
        public void onCommand(String resource, CommandOutcome outcome) {
            say("command " + resource + " " + outcome.status());
        }

        @Override
        public void onCatalogueChanged() {
            say("catalogue");
        }

        @Override
        public void onEpochChange(String previous, String current) {
            say("epoch " + previous + " " + current);
        }

        void say(String line) {
            // Read before the line is told: a test that sees it may set an action meant for the next call.
            Runnable action = fail;
            lines.add(line);
            if (action != null) {
                action.run();
            }
        }

        String next() throws InterruptedException {
            return lines.poll(FakeService.PATIENCE_SECONDS, TimeUnit.SECONDS);
        }
    }

    @BeforeEach
    void start() throws IOException {
        service = new FakeService();
        service.events();
    }

    @AfterEach
    void stop() {
        if (follower != null) {
            follower.close();
        }
        service.close();
    }

    HomeControlEvents follow(URI url) {
        follower = new HomeControlEvents("sonos", url, heard, clock, (signal, delay) -> {
            waits.add(delay);
            release.acquire();
        }, timer);
        heard.connected = follower::connected;
        follower.start();
        return follower;
    }

    Duration nextWait() throws InterruptedException {
        Duration wait = waits.poll(FakeService.PATIENCE_SECONDS, TimeUnit.SECONDS);
        assertThat(wait).as("the follower waits").isNotNull();
        return wait;
    }

    static String event(String type, String epoch, long seq, String resource, String data) {
        String where = resource == null ? "" : "\"resource\":\"" + resource + "\",";
        return "{\"type\":\"" + type + "\",\"service\":\"sonos\"," + where + "\"seq\":" + seq + ",\"epoch\":\"" + epoch
            + "\",\"data\":" + data + "}";
    }

    static String room(int volume) {
        return "{\"reported\":{\"volume\":" + volume + "},\"ramp\":null}";
    }

    static String snapshot(String epoch, long seq, String... rooms) {
        StringBuilder resources = new StringBuilder();
        for (String room : rooms) {
            resources.append(resources.isEmpty() ? "" : ",").append("\"rooms/").append(room).append("\":")
                .append(room(10));
        }
        return event("snapshot", epoch, seq, null, "{\"resources\":{" + resources + "}}");
    }

    FakeService.Stream opened(String... rooms) throws InterruptedException {
        FakeService.Stream stream = service.nextStream();
        stream.event(EPOCH + "-1", snapshot(EPOCH, 1, rooms));
        assertThat(heard.next()).isEqualTo("snapshot " + List.of(rooms).stream().map(r -> "rooms/" + r).sorted()
            .toList());
        return stream;
    }

    Integer volume(String room) {
        return follower.view().resource("rooms/" + room).map(state -> state.reported().volume()).orElse(null);
    }

    /** Ends the stream, lets the follower's wait run out, and takes the next connection. */
    FakeService.Stream reconnect(FakeService.Stream stream) throws InterruptedException {
        stream.end();
        nextWait();
        release.release();
        return service.nextStream();
    }

    /**
     * Sends whole lines and a comment after them, and waits until the follower has armed its timer for the comment: it
     * arms once for each line, before it looks at it, so by then it has dealt with every line before. Everything sent
     * earlier must already have been read.
     */
    void readUpToHere(FakeService.Stream stream, String lines) throws InterruptedException {
        int armed = timer.scheduled.get();
        stream.send(lines + ": marker\n");
        timer.awaitArmed(armed + (int) lines.chars().filter(c -> c == '\n').count() + 1);
    }

    void readUpToHere(FakeService.Stream stream) throws InterruptedException {
        readUpToHere(stream, "");
    }

    /** A first connection, ended; the second has the service's greeting read and nothing else. */
    FakeService.Stream resumed() throws InterruptedException {
        follow(service.url());
        FakeService.Stream first = opened("lounge");
        readUpToHere(first);
        int armed = timer.scheduled.get();
        FakeService.Stream second = reconnect(first);
        // The wait for the headers, the connection and the greeting each arm it.
        timer.awaitArmed(armed + 3);
        return second;
    }

    /** Ends the first stream and makes the next request's headers wait for the test. */
    CountDownLatch holdTheResumedHeaders(CountDownLatch asked) throws InterruptedException {
        follow(service.url());
        FakeService.Stream first = opened("lounge");
        readUpToHere(first);
        CountDownLatch send = new CountDownLatch(1);
        service.route("GET", "/v1/events", exchange -> {
            asked.countDown();
            send.await();
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, 0);
            exchange.getResponseBody().write(": heartbeat\n: marker\n".getBytes(StandardCharsets.UTF_8));
            exchange.getResponseBody().flush();
            new CountDownLatch(1).await();
        });
        first.end();
        nextWait();
        return send;
    }
}
