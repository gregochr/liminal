package org.gregochr.liminal.homecontrol;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** What the follower makes of the events it reads. */
class HomeControlEventsTest extends FollowerFixture {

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
    void anOccurrenceOfAnotherNameDoesNotSayTheCatalogueChanged() throws Exception {
        follow(service.url());
        FakeService.Stream stream = opened("lounge");

        stream.event(EPOCH + "-2", event("occurrence", EPOCH, 2, "household/home", "{\"name\":\"other\"}"));
        stream.event(EPOCH + "-3", event("state", EPOCH, 3, "rooms/lounge", room(3)));

        assertThat(heard.next()).isEqualTo("state rooms/lounge 3");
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
    void aDataLineAsLongAsTheLimitIsStillRead() throws Exception {
        follow(service.url());
        FakeService.Stream stream = opened("lounge");
        String line = "data:" + event("state", EPOCH, 2, "rooms/lounge", room(7));

        stream.send(line + " ".repeat(1_048_576 - line.length()) + "\n\n");

        assertThat(heard.next()).isEqualTo("state rooms/lounge 7");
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
