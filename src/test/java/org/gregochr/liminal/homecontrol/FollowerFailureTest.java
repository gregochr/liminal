package org.gregochr.liminal.homecontrol;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** What the follower survives, and how it stops. */
class FollowerFailureTest extends FollowerFixture {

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
    void anEventTooLargeToHoldEndsTheStream() throws Exception {
        follow(service.url());
        FakeService.Stream stream = opened("lounge");

        stream.send("data: " + "x".repeat(700_000) + "\ndata: " + "x".repeat(700_000) + "\n");

        assertThat(nextWait()).isEqualTo(Duration.ofSeconds(1));
        release.release();
        assertThat(service.nextStream().request().header("Last-Event-ID")).isNull();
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
    void inRealTimeItFollowsAndStops() throws Exception {
        Heard real = new Heard();
        try (HomeControlEvents events = HomeControlEvents.create("sonos", service.url(), real)) {
            events.start();
            service.nextStream().event(EPOCH + "-1", snapshot(EPOCH, 1, "lounge"));

            assertThat(real.next()).isEqualTo("snapshot [rooms/lounge]");
        }
    }
}
