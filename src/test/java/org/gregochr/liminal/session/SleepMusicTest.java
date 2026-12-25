package org.gregochr.liminal.session;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;

/** How a sleep's music is started and ended, and what a newer session leaves an older one. */
class SleepMusicTest extends EngineFixture {

    private static final List<String> ONE = List.of("lounge");

    private static final String FAILED = "failed it did not start playing";

    private void afterThePlay(Consumer<FakeSonos.Room> then) {
        sonos.after = line -> {
            if (line.endsWith("/favourites/radio_one")) {
                then.accept(sonos.room("lounge"));
            }
        };
    }

    private boolean began() {
        return store.get(SLEEP_KEY).getMusicStartedAt() != null;
    }

    @ParameterizedTest
    @CsvSource({"STOPPED, 19, 21", "TRANSITIONING, 59, 61"})
    void aPlayIsGivenItsTimeToStartAndNoMore(String playback, long before, long after) {
        afterThePlay(room -> room.playback = playback);

        startSleep(sleep(ONE, List.of()));
        seconds(before);
        assertThat(news).doesNotContain(FAILED);
        seconds(after - before);

        assertThat(news).contains(FAILED);
        assertThat(began()).isFalse();
    }

    @Test
    void aPlayThatStartsIsKeptAsTheStartOfTheMusic() {
        startSleep(sleep(ONE, List.of()));
        seconds(5);

        assertThat(began()).isTrue();
        assertThat(applied("ramp ")).hasSize(1);
        assertThat(news).doesNotContain(FAILED);
    }

    @Test
    void withNoRoomOnlineNothingIsPlayedAndThatIsSaid() {
        sonos.room("lounge").online = false;

        startSleep(sleep(ONE, List.of()));
        seconds(5);

        assertThat(news).contains("failed no room is online");
        assertThat(sonos.sent).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aStopWhileThePlayIsAwaitedEndsTheWaitWithNothingFaded(boolean lost) {
        afterThePlay(room -> room.playback = "STOPPED");
        startSleep(sleep(ONE, List.of()));
        seconds(3);

        if (lost) {
            startSleep(new SleepPlan(8, ONE, "radio_one", List.of(), 30, "logarithmic"));
        } else {
            engine.stopSleep(USER);
        }
        seconds(60);

        assertThat(applied("ramp ")).isEmpty();
        assertThat(store.get(SLEEP_KEY).getMusicStartedAt()).isNull();
        assertThat(news.stream().filter(FAILED::equals).count()).isEqualTo(lost ? 1 : 0);
    }

    @Test
    void aRegroupBeforeTheFadeCouldBePostedEndsIt() {
        sonos.fail("/ramp", FakeApi.Fault.OFFLINE, 1);
        startSleep(sleep(ONE, List.of()));
        seconds(5);
        sonos.group("lounge", "study");
        seconds(30);

        assertThat(alerts).containsExactly("Fade ended early");
        assertThat(applied("ramp ")).isEmpty();
    }

    @Test
    void theMusicIsPausedAtTheEndWhereNoFadeCouldBeSeen() {
        sonos.fail("/ramp", FakeApi.Fault.OFFLINE, 1_000);
        startSleep(sleep(ONE, List.of()));
        minutes(29);
        assertThat(applied("pause")).isEmpty();
        minutes(2);

        assertThat(applied("pause")).containsExactly("pause lounge");
    }

    // What a newer session leaves an older one

    private static SleepPlan theirs(List<String> rooms) {
        return new SleepPlan(8, rooms, "radio_one", List.of(), 30, "logarithmic");
    }

    @Test
    void aSleepThatLosesSomeOfItsRoomsKeepsThoseItPlayedInToQuieten() {
        startSleep(sleep(List.of("lounge", "bed1"), List.of()));
        seconds(10);

        startSleep(theirs(ONE));
        sim.runNow();

        assertThat(store.get(SLEEP_KEY).getLeftOver()).startsWith("sonos:bed1=").doesNotContain("lounge=");
        assertThat(store.get(SLEEP_KEY).getRooms()).isEqualTo("bed1");
    }

    @Test
    void aWakeThatLosesSomeOfItsRoomsKeepsNoneToQuieten() {
        startWake(wake(List.of("lounge", "bed1"), List.of(), 10, 40, 20));
        seconds(10);

        startSleep(theirs(ONE));
        sim.runNow();

        assertThat(store.get(WAKE_KEY).getLeftOver()).isNullOrEmpty();
        assertThat(store.get(WAKE_KEY).getRooms()).isEqualTo("bed1");
    }

    @Test
    void aSessionThatLosesOnlyLightsLeavesNoRoomBehind() {
        startSleep(sleep(ONE, List.of(LAMPS)));
        seconds(10);

        startSleep(new SleepPlan(8, List.of("bed1"), "radio_one", sleep().hueGroups(), 30, "logarithmic"));
        sim.runNow();

        assertThat(store.get(SLEEP_KEY).getLeftOver()).isNullOrEmpty();
        assertThat(store.get(SLEEP_KEY).getLights()).isEmpty();
    }

    @Test
    void aSessionWithNothingLeftIsDroppedAndCannotBeStopped() {
        engine.resume();
        startSleep(sleep(ONE, List.of()));
        seconds(10);
        startSleep(theirs(ONE));
        seconds(10);
        sonos.sent.clear();

        assertThat(engine.stopSleep(USER).join()).isEqualTo(StopOutcome.NO_SESSION);
        assertThat(sonos.sent).isEmpty();
    }

    @Test
    void aSessionOverForAnHourIsForgottenWhenTheNextIsStarted() {
        engine.resume();
        startSleep(sleep(ONE, List.of()));
        minutes(100);
        assertThat(engine.sessions(USER)).isEmpty();

        startSleep(theirs(List.of("bed1")));
        sim.runNow();

        assertThat(engine.stopSleep(USER).join()).isEqualTo(StopOutcome.NO_SESSION);
    }
}
