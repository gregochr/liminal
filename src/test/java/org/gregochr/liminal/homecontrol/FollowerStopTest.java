package org.gregochr.liminal.homecontrol;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

/** How the follower stops: each way of stopping it, where that way alone does the work. */
class FollowerStopTest extends FollowerFixture {

    @Test
    void closingWhileItWaitsStopsItAtOnce() throws Exception {
        follow(FakeService.nothingListens());
        nextWait();

        follower.close();

        assertThat(follower.running()).isFalse();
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
    void closingBeforeItHasStartedMeansItNeverAsks() {
        follower = new HomeControlEvents("sonos", service.url(), heard, clock, (signal, delay) -> { }, timer);
        follower.close();

        follower.start();
        follower.close();

        assertThat(follower.running()).isFalse();
        assertThat(timer.scheduled).hasValue(0);
        assertThat(service.requests()).isEmpty();
    }

    @Test
    void aStopThatLandsBetweenTheHeadersAndTheBodyLeavesTheBodyUnread() throws Exception {
        CountDownLatch answered = new CountDownLatch(1);
        // The first cancel is of the wait for the headers: they have come, and the body is not yet taken.
        timer.onCancel = () -> {
            timer.onCancel = () -> { };
            answered.countDown();
            try {
                new CountDownLatch(1).await();
            } catch (InterruptedException e) {
                // close() interrupts only after it has asked for the stop.
            }
        };
        follow(service.url());
        assertThat(answered.await(FakeService.PATIENCE_SECONDS, TimeUnit.SECONDS)).isTrue();

        follower.close();

        assertThat(follower.running()).isFalse();
        assertThat(timer.scheduled).as("no silence timer for a body never read").hasValue(1);
    }

    @Test
    void closingEndsTheStreamEvenIfAListenerSwallowsTheInterrupt() throws Exception {
        follow(service.url());
        FakeService.Stream stream = opened("lounge");
        CountDownLatch inCall = new CountDownLatch(1);
        CountDownLatch interrupted = new CountDownLatch(1);
        CountDownLatch resume = new CountDownLatch(1);
        heard.fail = () -> {
            heard.fail = null;
            inCall.countDown();
            try {
                new CountDownLatch(1).await();
            } catch (InterruptedException e) {
                interrupted.countDown();
                awaitWhatever(resume);
            }
        };
        stream.event(EPOCH + "-2", event("state", EPOCH, 2, "rooms/lounge", room(2)));
        assertThat(heard.next()).isEqualTo("state rooms/lounge 2");
        assertThat(inCall.await(FakeService.PATIENCE_SECONDS, TimeUnit.SECONDS)).isTrue();
        Thread closing = Thread.ofVirtual().start(follower::close);
        assertThat(interrupted.await(FakeService.PATIENCE_SECONDS, TimeUnit.SECONDS)).isTrue();

        stream.event(EPOCH + "-3", event("state", EPOCH, 3, "rooms/lounge", room(3)));
        resume.countDown();

        assertThat(closing.join(Duration.ofSeconds(FakeService.PATIENCE_SECONDS))).isTrue();
        assertThat(follower.running()).isFalse();
        assertThat(heard.lines).as("nothing is heard after the close").isEmpty();
    }

    @Test
    void anInterruptedCloseGivesUpWaitingAndKeepsTheInterrupt() throws Exception {
        follow(service.url());
        FakeService.Stream stream = opened("lounge");
        CountDownLatch inCall = new CountDownLatch(1);
        CountDownLatch resume = new CountDownLatch(1);
        heard.fail = () -> {
            inCall.countDown();
            awaitWhatever(resume);
        };
        stream.event(EPOCH + "-2", event("state", EPOCH, 2, "rooms/lounge", room(2)));
        assertThat(inCall.await(FakeService.PATIENCE_SECONDS, TimeUnit.SECONDS)).isTrue();
        Thread.currentThread().interrupt();

        follower.close();

        assertThat(Thread.interrupted()).isTrue();
        assertThat(follower.running()).as("the listener still holds it").isTrue();
        assertThat(timer.closed).isTrue();
        resume.countDown();
    }

    @Test
    void anInterruptWhileItWaitsForAnAnswerEndsTheFollower() throws Exception {
        CompletableFuture<Thread> following = new CompletableFuture<>();
        heard.fail = () -> following.complete(Thread.currentThread());
        CountDownLatch asked = new CountDownLatch(1);
        holdTheResumedHeaders(asked);
        Thread thread = following.get(FakeService.PATIENCE_SECONDS, TimeUnit.SECONDS);
        int armed = timer.scheduled.get();
        release.release();
        assertThat(asked.await(FakeService.PATIENCE_SECONDS, TimeUnit.SECONDS)).isTrue();
        timer.awaitArmed(armed + 1);

        thread.interrupt();

        assertThat(thread.join(Duration.ofSeconds(FakeService.PATIENCE_SECONDS))).isTrue();
    }

    @Test
    void closingLetsGoOfTheConnectionsToTheService() throws Exception {
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            server.setSoTimeout(FakeService.PATIENCE_SECONDS * 1000);
            follow(URI.create("http://127.0.0.1:" + server.getLocalPort()));
            try (Socket connection = server.accept()) {
                connection.setSoTimeout(FakeService.PATIENCE_SECONDS * 1000);
                BufferedReader request = new BufferedReader(
                    new InputStreamReader(connection.getInputStream(), StandardCharsets.US_ASCII));
                String line = request.readLine();
                while (!line.isEmpty()) {
                    line = request.readLine();
                }
                // An answer that leaves the connection open for the next request.
                connection.getOutputStream().write("HTTP/1.1 503 Busy\r\nContent-Length: 0\r\n\r\n"
                    .getBytes(StandardCharsets.US_ASCII));
                connection.getOutputStream().flush();
                nextWait();

                follower.close();

                assertThat(request.read()).as("the follower closed its end").isEqualTo(-1);
            }
        }
    }

    /** Waits for the latch without letting an interrupt end the wait, as a listener might. */
    private static void awaitWhatever(CountDownLatch latch) {
        boolean waiting = true;
        while (waiting) {
            try {
                waiting = !latch.await(FakeService.PATIENCE_SECONDS, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                // Swallowed on purpose.
            }
        }
    }
}
