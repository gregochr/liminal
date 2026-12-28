package org.gregochr.liminal.homecontrol;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** When the follower connects again, what it asks for, and when its stream counts as current. */
@ExtendWith(OutputCaptureExtension.class)
class FollowerReconnectTest extends FollowerFixture {

    @ParameterizedTest
    @ValueSource(strings = {":heartbeat", ":heartbeat 2027-01-10T08:00:15.000Z"})
    void everyLineArmsTheSilenceTimerAgainAndTheEndCancelsIt(String heartbeat) throws Exception {
        follow(service.url());
        FakeService.Stream stream = service.nextStream();
        // The wait for the headers arms it, then the connection, then the comment the fake service greets with.
        timer.awaitArmed(3);
        assertThat(follower.connected()).as("nothing but a comment has been said").isFalse();
        assertThat(timer.cancelled).hasValue(2);

        stream.send(heartbeat + "\n");
        timer.awaitArmed(4);
        assertThat(timer.cancelled).hasValue(3);
        assertThat(follower.connected()).as("a fresh stream needs its snapshot").isFalse();

        stream.end();
        nextWait();
        assertThat(timer.scheduled).hasValue(4);
        assertThat(timer.cancelled).hasValue(4);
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

    @Test
    void aResumedStreamIsNotCurrentUntilTheServiceShowsWhatWasMissed() throws Exception {
        FakeService.Stream second = resumed();
        readUpToHere(second);
        assertThat(follower.connected()).isFalse();

        readUpToHere(second, ":heartbeat\n");

        assertThat(follower.connected()).isTrue();
    }

    /** What follows the word is never read, so anything will do. */
    @ParameterizedTest
    @ValueSource(strings = {
        ": heartbeat",
        ":heartbeat 2027-01-10T08:00:15.000Z",
        ": heartbeat 2027-01-10T08:00:15.000Z",
        ":heartbeat not a time",
        ":heartbeat ",
    })
    void aHeartbeatInAnyOfItsFormsMakesAResumedStreamCurrent(String heartbeat) throws Exception {
        FakeService.Stream second = resumed();

        readUpToHere(second, heartbeat + "\n");

        assertThat(follower.connected()).isTrue();
    }

    @Test
    void theTimeOnACommentOfItsOwnIsIgnoredAndTheHeartbeatBeforeItCounts() throws Exception {
        FakeService.Stream second = resumed();
        readUpToHere(second, ":ts 2026-12-28T19:00:00.000Z\n");
        assertThat(follower.connected()).isFalse();

        readUpToHere(second, ":heartbeat\n:ts 2026-12-28T19:00:15.000Z\n");

        assertThat(follower.connected()).isTrue();
        assertThat(waits).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        ":heartbeats",
        ": heartbeats 2027-01-10T08:00:15.000Z",
        ":heartbeat2027-01-10T08:00:15.000Z",
        ":  heartbeat",
        ":no heartbeat",
        ":something else",
        "xheartbeat",
    })
    void noOtherLineMakesAResumedStreamCurrent(String line) throws Exception {
        FakeService.Stream second = resumed();

        readUpToHere(second, line + "\n");

        assertThat(follower.connected()).isFalse();
    }

    @Test
    void aReplayedEventMakesAResumedStreamCurrent() throws Exception {
        FakeService.Stream second = resumed();

        second.event(EPOCH + "-2", event("state", EPOCH, 2, "rooms/lounge", room(2)));

        assertThat(heard.next()).isEqualTo("state rooms/lounge 2");
        assertThat(follower.connected()).isTrue();
    }

    @Test
    void anEventAlreadySeenStillMakesAResumedStreamCurrent() throws Exception {
        FakeService.Stream second = resumed();

        String seen = event("state", EPOCH, 1, "rooms/lounge", room(1));

        readUpToHere(second, "id: " + EPOCH + "-1\ndata: " + seen + "\n\n");

        assertThat(follower.connected()).isTrue();
        assertThat(volume("lounge")).isEqualTo(10);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "command|{\"status\":\"succeeded\"}|command rooms/lounge succeeded",
        "occurrence|{\"name\":\"catalogue-changed\"}|catalogue",
    })
    void aReplayedEventThatIsNotAStateMakesAResumedStreamCurrent(String type, String data, String told)
            throws Exception {
        FakeService.Stream second = resumed();

        second.event(EPOCH + "-2", event(type, EPOCH, 2, "rooms/lounge", data));

        assertThat(heard.next()).isEqualTo(told);
        assertThat(follower.connected()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {":heartbeat", ":heartbeat 2027-01-10T08:00:15.000Z"})
    void aHeartbeatInTheMiddleOfAnEventDoesNotMakeAResumedStreamCurrent(String heartbeat) throws Exception {
        FakeService.Stream second = resumed();

        readUpToHere(second, "data: {\n" + heartbeat + "\n");

        assertThat(follower.connected()).isFalse();
    }

    @Test
    void eachOutageIsWarnedOfOnce(CapturedOutput output) throws Exception {
        service.answer("GET", "/v1/events", 503, "");
        follow(service.url());
        nextWait();
        release.release();
        nextWait();
        assertThat(output.getOut()).containsOnlyOnce("The sonos event stream is down");

        service.events();
        release.release();
        FakeService.Stream stream = opened("lounge");
        stream.end();
        nextWait();

        assertThat(output.getOut().split("The sonos event stream is down", -1)).hasSize(3);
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
    void aTrailingSlashInTheAddressDoesNotDouble() throws Exception {
        follow(URI.create(service.url() + "/"));

        assertThat(service.nextStream().request().path()).isEqualTo("/v1/events");
    }
}
