package org.gregochr.liminal.homecontrol;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The follower against a fake stream. Its waits and its silence timer are held by the test: a wait ends when the test
 * releases it, and silence is declared by firing the timer the follower armed.
 */
class HomeControlEventsTest {

    private static final String EPOCH = "00000000-0000-4000-8000-000000000001";
    private static final String NEXT_EPOCH = "00000000-0000-4000-8000-000000000002";

    private final MutableClock clock = new MutableClock();
    private final BlockingQueue<Duration> waits = new LinkedBlockingQueue<>();
    private final Semaphore release = new Semaphore(0);
    private final Timer timer = new Timer();
    private final Heard heard = new Heard();

    private FakeService service;
    private HomeControlEvents follower;

    /** The silence timer: it remembers what was armed last. */
    private static final class Timer implements IdleTimer {

        private volatile Runnable task;
        private volatile Duration delay;
        private volatile boolean closed;
        private final BlockingQueue<Integer> armed = new LinkedBlockingQueue<>();
        private final AtomicInteger scheduled = new AtomicInteger();
        private final AtomicInteger cancelled = new AtomicInteger();
        private volatile int failOnArming;

        @Override
        public Runnable schedule(Duration after, Runnable armedTask) {
            delay = after;
            task = armedTask;
            int count = scheduled.incrementAndGet();
            armed.add(count);
            if (count == failOnArming) {
                throw new AssertionError("connection");
            }
            return cancelled::incrementAndGet;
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
    private static final class Heard implements HomeControlListener {

        private final BlockingQueue<String> lines = new LinkedBlockingQueue<>();
        private volatile Runnable fail;
        private final BlockingQueue<Boolean> connectedAtSnapshot = new LinkedBlockingQueue<>();
        private volatile BooleanSupplier connected = () -> false;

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

        private void say(String line) {
            lines.add(line);
            if (fail != null) {
                fail.run();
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

    private HomeControlEvents follow(URI url) {
        follower = new HomeControlEvents("sonos", url, heard, clock, (signal, delay) -> {
            waits.add(delay);
            release.acquire();
        }, timer);
        heard.connected = follower::connected;
        follower.start();
        return follower;
    }

    private Duration nextWait() throws InterruptedException {
        Duration wait = waits.poll(FakeService.PATIENCE_SECONDS, TimeUnit.SECONDS);
        assertThat(wait).as("the follower waits").isNotNull();
        return wait;
    }

    private static String event(String type, String epoch, long seq, String resource, String data) {
        String where = resource == null ? "" : "\"resource\":\"" + resource + "\",";
        return "{\"type\":\"" + type + "\",\"service\":\"sonos\"," + where + "\"seq\":" + seq + ",\"epoch\":\"" + epoch
            + "\",\"data\":" + data + "}";
    }

    private static String room(int volume) {
        return "{\"reported\":{\"volume\":" + volume + "},\"ramp\":null}";
    }

    private static String snapshot(String epoch, long seq, String... rooms) {
        StringBuilder resources = new StringBuilder();
        for (String room : rooms) {
            resources.append(resources.isEmpty() ? "" : ",").append("\"rooms/").append(room).append("\":")
                .append(room(10));
        }
        return event("snapshot", epoch, seq, null, "{\"resources\":{" + resources + "}}");
    }

    private FakeService.Stream opened(String... rooms) throws InterruptedException {
        FakeService.Stream stream = service.nextStream();
        stream.event(EPOCH + "-1", snapshot(EPOCH, 1, rooms));
        assertThat(heard.next()).isEqualTo("snapshot " + List.of(rooms).stream().map(r -> "rooms/" + r).sorted()
            .toList());
        return stream;
    }

    private Integer volume(String room) {
        return follower.view().resource("rooms/" + room).map(state -> state.reported().volume()).orElse(null);
    }

    /** Ends the stream, lets the follower's wait run out, and takes the next connection. */
    private FakeService.Stream reconnect(FakeService.Stream stream) throws InterruptedException {
        stream.end();
        nextWait();
        release.release();
        return service.nextStream();
    }

    @Test
    void everyLineArmsTheSilenceTimerAgainAndTheEndCancelsIt() throws Exception {
        follow(service.url());
        FakeService.Stream stream = service.nextStream();
        // The wait for the headers arms it, then the connection, then the comment the fake service greets with.
        timer.awaitArmed(3);
        assertThat(follower.connected()).as("nothing but a comment has been said").isFalse();
        assertThat(timer.cancelled).hasValue(2);

        stream.send(": heartbeat\n");
        timer.awaitArmed(4);
        assertThat(timer.cancelled).hasValue(3);
        assertThat(follower.connected()).as("a fresh stream needs its snapshot").isFalse();

        stream.end();
        nextWait();
        assertThat(timer.scheduled).hasValue(4);
        assertThat(timer.cancelled).hasValue(4);
    }

    @ParameterizedTest
    @ValueSource(strings = {"200 application/json", "503 text/event-stream"})
    void aSnapshotInAnAnswerThatIsNotAStreamIsNotBelieved(String answer) throws Exception {
        String[] parts = answer.split(" ");
        service.answer("GET", "/v1/events", Integer.parseInt(parts[0]), Map.of("Content-Type", parts[1]),
            "id: " + EPOCH + "-1\ndata: " + snapshot(EPOCH, 1, "lounge") + "\n\n");
        follow(service.url());

        nextWait();

        assertThat(follower.view().resources()).isEmpty();
        assertThat(heard.lines).isEmpty();
    }

    @Test
    void aStreamThatCannotResumeMustBeginWithASnapshotEvenInTheSameEpoch() throws Exception {
        follow(service.url());
        FakeService.Stream first = service.nextStream();
        first.send("data: " + snapshot(EPOCH, 1, "lounge") + "\n\n");
        assertThat(heard.next()).startsWith("snapshot");
        FakeService.Stream second = reconnect(first);
        assertThat(second.request().header("Last-Event-ID")).isNull();

        second.event(EPOCH + "-2", event("state", EPOCH, 2, "rooms/lounge", room(2)));

        nextWait();
        assertThat(volume("lounge")).isEqualTo(10);
    }

    @Test
    void onlyAnOccurrenceCanSayTheCatalogueChanged() throws Exception {
        follow(service.url());
        FakeService.Stream stream = opened("lounge");

        stream.event(EPOCH + "-2", event("something", EPOCH, 2, "household/home",
            "{\"name\":\"catalogue-changed\"}"));
        stream.event(EPOCH + "-3", event("state", EPOCH, 3, "rooms/lounge", room(3)));

        assertThat(heard.next()).isEqualTo("state rooms/lounge 3");
    }

    @Test
    void aServiceThatIsDownAtStartIsOnlyNotConnected() throws Exception {
        follow(FakeService.nothingListens());

        for (int seconds : new int[] {1, 2, 4, 8, 16, 30, 30}) {
            assertThat(nextWait()).isEqualTo(Duration.ofSeconds(seconds));
            release.release();
        }
        assertThat(follower.connected()).isFalse();
        assertThat(follower.view().resources()).isEmpty();
        assertThat(follower.view().resource("rooms/lounge")).isEmpty();
        assertThat(follower.running()).isTrue();
    }

    @Test
    void aSnapshotBecomesTheStateAndTheRequestSaysWhoAsks() throws Exception {
        follow(service.url());

        FakeService.Stream stream = opened("lounge", "bed1");

        assertThat(follower.connected()).isTrue();
        assertThat(volume("lounge")).isEqualTo(10);
        assertThat(follower.view().resources()).containsOnlyKeys("rooms/lounge", "rooms/bed1");
        assertThat(stream.request().header("X-Client-Id")).isEqualTo("liminal");
        assertThat(stream.request().header("Accept")).isEqualTo("text/event-stream");
        assertThat(stream.request().header("Last-Event-ID")).isNull();
        assertThat(timer.delay).isEqualTo(Duration.ofSeconds(45));
    }

    @Test
    void statesCommandsAndCatalogueChangesAreTold() throws Exception {
        follow(service.url());
        FakeService.Stream stream = opened("lounge");

        stream.send(": heartbeat\n\n");
        stream.event(EPOCH + "-2", event("state", EPOCH, 2, "rooms/lounge", room(20)));
        assertThat(heard.next()).isEqualTo("state rooms/lounge 20");
        assertThat(volume("lounge")).isEqualTo(20);
        stream.event(EPOCH + "-3", event("state", EPOCH, 3, "rooms/new", room(5)));
        assertThat(heard.next()).isEqualTo("state rooms/new 5");
        assertThat(volume("new")).isEqualTo(5);
        stream.event(EPOCH + "-4", event("command", EPOCH, 4, "rooms/lounge", "{\"status\":\"succeeded\"}"));
        assertThat(heard.next()).isEqualTo("command rooms/lounge succeeded");
        stream.event(EPOCH + "-5", event("occurrence", EPOCH, 5, "household/home", "{\"name\":\"other\"}"));
        stream.event(EPOCH + "-6", event("something", EPOCH, 6, "rooms/lounge", "{}"));
        stream.event(EPOCH + "-7", event("state", EPOCH, 7, null, room(99)));
        stream.event(EPOCH + "-8", event("occurrence", EPOCH, 8, "household/home",
            "{\"name\":\"catalogue-changed\"}"));
        assertThat(heard.next()).isEqualTo("catalogue");
        assertThat(volume("lounge")).isEqualTo(20);
    }

    @Test
    void anEventNoNewerThanTheLastAppliedIsIgnored() throws Exception {
        follow(service.url());
        FakeService.Stream stream = opened("lounge");

        stream.event(EPOCH + "-5", event("state", EPOCH, 5, "rooms/lounge", room(50)));
        stream.event(EPOCH + "-5", event("state", EPOCH, 5, "rooms/lounge", room(51)));
        stream.event(EPOCH + "-4", event("state", EPOCH, 4, "rooms/lounge", room(40)));
        stream.event(EPOCH + "-6", event("state", EPOCH, 6, "rooms/lounge", room(60)));

        assertThat(heard.next()).isEqualTo("state rooms/lounge 50");
        assertThat(heard.next()).isEqualTo("state rooms/lounge 60");
    }

    @Test
    void anEventMaySpanSeveralDataLinesAndEmptyEventsAreSkipped() throws Exception {
        follow(service.url());
        FakeService.Stream stream = opened("lounge");

        stream.send("\nretry: 5\n\n");
        String state = event("state", EPOCH, 2, "rooms/lounge", room(33));
        int split = state.indexOf("\"seq\"");
        stream.send("id:" + EPOCH + "-2\ndata:" + state.substring(0, split) + "\ndata: " + state.substring(split)
            + "\n\n");

        assertThat(heard.next()).isEqualTo("state rooms/lounge 33");
    }

    @Test
    void itResumesFromTheLastEventAndKeepsItsStateWhileItDoes() throws Exception {
        follow(service.url());
        FakeService.Stream first = opened("lounge");
        first.event(EPOCH + "-7", event("state", EPOCH, 7, "rooms/lounge", room(20)));
        assertThat(heard.next()).isEqualTo("state rooms/lounge 20");

        first.end();
        nextWait();
        assertThat(follower.connected()).isFalse();
        assertThat(volume("lounge")).isEqualTo(20);
        release.release();
        FakeService.Stream second = service.nextStream();

        assertThat(second.request().header("Last-Event-ID")).isEqualTo(EPOCH + "-7");
        second.event(EPOCH + "-8", event("state", EPOCH, 8, "rooms/lounge", room(25)));
        assertThat(heard.next()).isEqualTo("state rooms/lounge 25");
        assertThat(follower.connected()).isTrue();
    }

    @Test
    void fortyFiveSecondsOfSilenceEndsTheStreamAndItResumes() throws Exception {
        follow(service.url());
        FakeService.Stream first = opened("lounge");
        assertThat(timer.delay).isEqualTo(Duration.ofSeconds(45));

        timer.fire();

        assertThat(nextWait()).isEqualTo(Duration.ofSeconds(1));
        assertThat(follower.connected()).isFalse();
        release.release();
        assertThat(service.nextStream().request().header("Last-Event-ID")).isEqualTo(EPOCH + "-1");
        first.end();
    }

    @Test
    void aSnapshotReplacesTheStateAndANewEpochIsReportedBeforeIt() throws Exception {
        follow(service.url());
        FakeService.Stream first = opened("lounge", "bed1");
        FakeService.Stream second = reconnect(first);

        second.event(NEXT_EPOCH + "-1", snapshot(NEXT_EPOCH, 1, "study"));

        assertThat(heard.next()).isEqualTo("epoch " + EPOCH + " " + NEXT_EPOCH);
        assertThat(heard.next()).isEqualTo("snapshot [rooms/study]");
        assertThat(follower.view().resources()).containsOnlyKeys("rooms/study");
        assertThat(follower.view().epoch()).isEqualTo(NEXT_EPOCH);
    }

    @Test
    void aSnapshotOfTheSameEpochIsNotAChangeOfEpoch() throws Exception {
        follow(service.url());
        FakeService.Stream first = opened("lounge", "bed1");
        FakeService.Stream second = reconnect(first);

        second.event(EPOCH + "-9", snapshot(EPOCH, 9, "bed1"));

        assertThat(heard.next()).isEqualTo("snapshot [rooms/bed1]");
        assertThat(follower.view().epoch()).isEqualTo(EPOCH);
        assertThat(volume("lounge")).isNull();
    }

    private static List<String> brokenEvents() {
        return List.of(
            event("state", NEXT_EPOCH, 5, "rooms/lounge", room(1)),
            "not json",
            "[1]",
            "{\"epoch\":\"" + EPOCH + "\",\"seq\":5}",
            "{\"type\":\"state\",\"seq\":5}",
            "{\"type\":\"state\",\"epoch\":\"" + EPOCH + "\"}",
            event("snapshot", EPOCH, 5, null, "{}"));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2, 3, 4, 5, 6})
    void whatCannotBeTrustedEndsTheStreamAndTheNextStartsFromASnapshot(int index) throws Exception {
        follow(service.url());
        FakeService.Stream first = opened("lounge");

        first.event(EPOCH + "-5", brokenEvents().get(index));

        assertThat(nextWait()).isEqualTo(Duration.ofSeconds(1));
        release.release();
        assertThat(service.nextStream().request().header("Last-Event-ID")).isNull();
        assertThat(volume("lounge")).isEqualTo(10);
    }

    @Test
    void aFreshStreamMustBeginWithASnapshot() throws Exception {
        follow(service.url());
        FakeService.Stream stream = service.nextStream();

        stream.event(EPOCH + "-2", event("state", EPOCH, 2, "rooms/lounge", room(1)));

        assertThat(nextWait()).isEqualTo(Duration.ofSeconds(1));
        assertThat(follower.connected()).isFalse();
        assertThat(follower.view().resources()).isEmpty();
    }

    @Test
    void anEventTooLargeToHoldEndsTheStream() throws Exception {
        follow(service.url());
        FakeService.Stream stream = opened("lounge");

        stream.send("data: " + "x".repeat(700_000) + "\ndata: " + "x".repeat(700_000) + "\n");

        assertThat(nextWait()).isEqualTo(Duration.ofSeconds(1));
        release.release();
        assertThat(service.nextStream().request().header("Last-Event-ID")).isNull();
    }

    @Test
    void anIdThatCannotGoInAHeaderIsNotResumedFrom() throws Exception {
        follow(service.url());
        FakeService.Stream stream = service.nextStream();
        stream.event("odd id", snapshot(EPOCH, 1, "lounge"));
        assertThat(heard.next()).startsWith("snapshot");

        FakeService.Stream second = reconnect(stream);

        assertThat(second.request().header("Last-Event-ID")).isNull();
    }

    @Test
    void theWaitStartsOverOnlyAfterAHealthyMinute() throws Exception {
        follow(service.url());
        FakeService.Stream stream = opened("lounge");
        clock.advance(Duration.ofSeconds(59));
        stream.end();
        assertThat(nextWait()).isEqualTo(Duration.ofSeconds(1));
        release.release();

        FakeService.Stream second = service.nextStream();
        second.event(EPOCH + "-2", event("state", EPOCH, 2, "rooms/lounge", room(2)));
        assertThat(heard.next()).isEqualTo("state rooms/lounge 2");
        clock.advance(Duration.ofSeconds(59));
        second.end();
        assertThat(nextWait()).isEqualTo(Duration.ofSeconds(2));
        release.release();

        FakeService.Stream third = service.nextStream();
        third.event(EPOCH + "-3", event("state", EPOCH, 3, "rooms/lounge", room(3)));
        assertThat(heard.next()).isEqualTo("state rooms/lounge 3");
        clock.advance(Duration.ofSeconds(60));
        third.end();
        assertThat(nextWait()).isEqualTo(Duration.ofSeconds(1));
        release.release();

        FakeService.Stream fourth = service.nextStream();
        fourth.event(EPOCH + "-4", event("state", EPOCH, 4, "rooms/lounge", room(4)));
        assertThat(heard.next()).isEqualTo("state rooms/lounge 4");
        clock.advance(Duration.ofSeconds(60));
        fourth.event(EPOCH + "-5", event("state", EPOCH, 5, "rooms/lounge", room(5)));
        assertThat(heard.next()).isEqualTo("state rooms/lounge 5");
        fourth.end();
        assertThat(nextWait()).as("healthy since it was opened, not since its last event")
            .isEqualTo(Duration.ofSeconds(1));
    }

    @ParameterizedTest
    @ValueSource(strings = {"503", "200"})
    void anAnswerThatIsNotAnEventStreamIsRetried(String status) throws Exception {
        service.answer("GET", "/v1/events", Integer.parseInt(status), Map.of("Content-Type", "application/json"),
            "{}");
        follow(service.url());

        assertThat(nextWait()).isEqualTo(Duration.ofSeconds(1));
        assertThat(follower.connected()).isFalse();
        release.release();
        assertThat(nextWait()).isEqualTo(Duration.ofSeconds(2));
        assertThat(service.requests()).hasSize(2);
    }

    private static List<Runnable> failures() {
        return List.of(
            () -> {
                throw new IllegalStateException("listener");
            },
            () -> {
                throw new AssertionError("listener");
            },
            () -> {
                throw new StackOverflowError("listener");
            });
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2})
    void aListenerThatThrowsEvenAnErrorDoesNotStopTheFollower(int failure) throws Exception {
        heard.fail = failures().get(failure);
        follow(service.url());
        FakeService.Stream stream = opened("lounge");

        stream.event(EPOCH + "-2", event("state", EPOCH, 2, "rooms/lounge", room(2)));

        assertThat(heard.next()).isEqualTo("state rooms/lounge 2");
        assertThat(follower.connected()).isTrue();
        assertThat(follower.running()).isTrue();
    }

    @Test
    void anErrorWhileFollowingAConnectionIsFollowedByAnotherConnection() throws Exception {
        // The second arming is the connection's own, once the headers have come.
        timer.failOnArming = 2;
        follow(service.url());
        service.nextStream();

        assertThat(nextWait()).isEqualTo(Duration.ofSeconds(1));
        release.release();
        service.nextStream().event(EPOCH + "-1", snapshot(EPOCH, 1, "lounge"));
        assertThat(heard.next()).startsWith("snapshot");
    }

    @Test
    void aListenerIsToldOfASnapshotByAFollowerThatAlreadyCountsAsConnected() throws Exception {
        follow(service.url());

        opened("lounge");

        assertThat(heard.connectedAtSnapshot.poll(FakeService.PATIENCE_SECONDS, TimeUnit.SECONDS)).isTrue();
    }

    @Test
    void theStateAndTheRunItCameFromAreReadTogether() throws Exception {
        follow(service.url());
        assertThat(follower.view()).isEqualTo(new FollowedState(null, Map.of()));

        FakeService.Stream first = opened("lounge");

        FollowedState before = follower.view();
        assertThat(before.epoch()).isEqualTo(EPOCH);
        assertThat(before.resources()).containsOnlyKeys("rooms/lounge");
        reconnect(first).event(NEXT_EPOCH + "-1", snapshot(NEXT_EPOCH, 1, "study"));
        assertThat(heard.next()).startsWith("epoch");
        assertThat(heard.next()).isEqualTo("snapshot [rooms/study]");
        assertThat(follower.view().epoch()).isEqualTo(NEXT_EPOCH);
        assertThat(follower.view().resources()).containsOnlyKeys("rooms/study");
        assertThat(before.resources()).containsOnlyKeys("rooms/lounge");
    }

    /** Sends a comment and waits until the follower has armed its timer for it, so all before it has been read. */
    private void readUpToHere(FakeService.Stream stream) throws InterruptedException {
        int armed = timer.scheduled.get();
        stream.send(": marker\n");
        timer.awaitArmed(armed + 1);
    }

    /** A first connection, ended; the second has the service's greeting read and nothing else. */
    private FakeService.Stream resumed() throws InterruptedException {
        follow(service.url());
        FakeService.Stream first = opened("lounge");
        readUpToHere(first);
        int armed = timer.scheduled.get();
        FakeService.Stream second = reconnect(first);
        // The wait for the headers, the connection and the greeting each arm it.
        timer.awaitArmed(armed + 3);
        return second;
    }

    @Test
    void aResumedStreamIsNotCurrentUntilTheServiceShowsWhatWasMissed() throws Exception {
        FakeService.Stream second = resumed();
        readUpToHere(second);
        assertThat(follower.connected()).isFalse();

        second.send(": heartbeat\n");
        readUpToHere(second);

        assertThat(follower.connected()).isTrue();
    }

    @Test
    void aReplayedEventMakesAResumedStreamCurrent() throws Exception {
        FakeService.Stream second = resumed();

        second.event(EPOCH + "-2", event("state", EPOCH, 2, "rooms/lounge", room(2)));

        assertThat(heard.next()).isEqualTo("state rooms/lounge 2");
        assertThat(follower.connected()).isTrue();
    }

    @Test
    void aSnapshotMakesAResumedStreamCurrent() throws Exception {
        heard.connectedAtSnapshot.clear();
        FakeService.Stream second = resumed();
        heard.connectedAtSnapshot.clear();

        second.event(EPOCH + "-9", snapshot(EPOCH, 9, "lounge"));

        assertThat(heard.next()).startsWith("snapshot");
        assertThat(heard.connectedAtSnapshot.poll(FakeService.PATIENCE_SECONDS, TimeUnit.SECONDS)).isTrue();
    }

    /** Ends the first stream and makes the next request's headers wait for the test. */
    private CountDownLatch holdTheResumedHeaders(CountDownLatch asked) throws InterruptedException {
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

    @Test
    void aQuietResumedStreamIsWaitedForAsLongAsSilenceIsAllowed() throws Exception {
        CountDownLatch asked = new CountDownLatch(1);
        CountDownLatch send = holdTheResumedHeaders(asked);
        int armed = timer.scheduled.get();
        release.release();
        assertThat(asked.await(FakeService.PATIENCE_SECONDS, TimeUnit.SECONDS)).isTrue();

        // Nothing has come back, not even headers: only the silence timer limits the wait.
        timer.awaitArmed(armed + 1);
        assertThat(timer.delay).isEqualTo(Duration.ofSeconds(45));
        assertThat(follower.connected()).isFalse();
        send.countDown();

        timer.awaitArmed(armed + 4);
        assertThat(follower.connected()).isTrue();
        assertThat(waits).isEmpty();
    }

    @Test
    void headersThatNeverComeAreSilenceLikeAnyOther() throws Exception {
        CountDownLatch asked = new CountDownLatch(1);
        holdTheResumedHeaders(asked);
        int armed = timer.scheduled.get();
        release.release();
        assertThat(asked.await(FakeService.PATIENCE_SECONDS, TimeUnit.SECONDS)).isTrue();
        timer.awaitArmed(armed + 1);

        timer.fire();

        assertThat(nextWait()).isEqualTo(Duration.ofSeconds(2));
        assertThat(follower.running()).isTrue();
    }

    @Test
    void aLineWithNoEndIsNotHeldWithoutLimit() throws Exception {
        follow(service.url());
        FakeService.Stream stream = opened("lounge");

        stream.send("data: " + "x".repeat(1_200_000));

        assertThat(nextWait()).isEqualTo(Duration.ofSeconds(1));
        release.release();
        assertThat(service.nextStream().request().header("Last-Event-ID")).isNull();
    }

    @Test
    void closingWhileItWaitsStopsItAtOnce() throws Exception {
        follow(FakeService.nothingListens());
        nextWait();

        follower.close();

        assertThat(follower.running()).isFalse();
        assertThat(timer.closed).isTrue();
    }

    @Test
    void anAddressThatIsNotHttpOnlyLeavesItUnconnected() throws Exception {
        follow(URI.create("ftp://192.0.2.1"));

        assertThat(nextWait()).isEqualTo(Duration.ofSeconds(1));
        release.release();
        assertThat(nextWait()).isEqualTo(Duration.ofSeconds(2));
        assertThat(follower.running()).isTrue();
    }

    @Test
    void anInterruptedCloseStillStopsItAndKeepsTheInterrupt() throws Exception {
        follow(FakeService.nothingListens());
        nextWait();
        Thread.currentThread().interrupt();

        follower.close();

        assertThat(Thread.interrupted()).isTrue();
        assertThat(timer.closed).isTrue();
    }

    @Test
    void closingWhileItReadsAStreamStopsIt() throws Exception {
        follow(service.url());
        opened("lounge");

        follower.close();

        assertThat(follower.running()).isFalse();
        assertThat(follower.connected()).isFalse();
        assertThat(waits).isEmpty();
    }

    @Test
    void closingWhileTheServiceHasNotAnsweredStopsIt() throws Exception {
        CountDownLatch asked = new CountDownLatch(1);
        CountDownLatch never = new CountDownLatch(1);
        service.route("GET", "/v1/events", exchange -> {
            asked.countDown();
            never.await();
        });
        follow(service.url());
        assertThat(asked.await(FakeService.PATIENCE_SECONDS, TimeUnit.SECONDS)).isTrue();

        follower.close();

        assertThat(follower.running()).isFalse();
        assertThat(waits).isEmpty();
    }

    @Test
    void itStartsOnlyOnceAndCanBeClosedUnstarted() throws IOException {
        follow(FakeService.nothingListens());
        assertThatThrownBy(follower::start).isInstanceOf(IllegalStateException.class);

        HomeControlEvents unstarted = HomeControlEvents.create("hue", service.url(), new HomeControlListener() { });
        unstarted.close();
        assertThat(unstarted.running()).isFalse();
    }

    @Test
    void aTrailingSlashInTheAddressDoesNotDouble() throws Exception {
        follow(URI.create(service.url() + "/"));

        assertThat(service.nextStream().request().path()).isEqualTo("/v1/events");
    }

    @Test
    void inRealTimeItFollowsAndStops() throws Exception {
        Heard real = new Heard();
        try (HomeControlEvents events = HomeControlEvents.create("sonos", service.url(), real)) {
            events.start();
            service.nextStream().event(EPOCH + "-1", snapshot(EPOCH, 1, "lounge"));

            assertThat(real.next()).isEqualTo("snapshot [rooms/lounge]");
        }
    }

    @Test
    void theDefaultListenerHearsEverythingQuietly() throws Exception {
        HomeControlListener silent = new HomeControlListener() { };

        assertThatCode(() -> {
            silent.onSnapshot(Map.of());
            silent.onState("rooms/lounge", null);
            silent.onCommand("rooms/lounge", null);
            silent.onCatalogueChanged();
            silent.onEpochChange(EPOCH, NEXT_EPOCH);
        }).doesNotThrowAnyException();
    }
}
