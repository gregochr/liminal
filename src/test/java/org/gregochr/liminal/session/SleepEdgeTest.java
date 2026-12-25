package org.gregochr.liminal.session;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;

/** A sleep's start and fade where the speakers do not do the plain thing. */
class SleepEdgeTest extends EngineFixture {

    private static final List<String> LOUNGE_ONLY = List.of("lounge");

    private static final String RAMP = "ramp rooms/lounge " + SLEEP_KEY;

    private void sleeping() {
        startSleep(sleep(LOUNGE_ONLY, List.of()));
        seconds(10);
    }

    /** What the room shows once the play has been answered, in place of playing it. */
    private void afterThePlay(Consumer<FakeSonos.Room> then) {
        sonos.after = line -> {
            if (line.endsWith("/favourites/radio_one")) {
                then.accept(sonos.room("lounge"));
            }
        };
    }

    @Test
    void aPlayThatNeverStartsIsReportedAfterTwentySeconds() {
        afterThePlay(room -> room.playback = "STOPPED");

        startSleep(sleep(LOUNGE_ONLY, List.of()));
        seconds(15);
        assertThat(news).noneMatch(entry -> entry.startsWith("failed"));
        seconds(15);

        assertThat(news).contains("failed it did not start playing");
        assertThat(applied("ramp ")).isEmpty();
    }

    @Test
    void anotherFavouritePlayingIsNotTakenForThePlayHavingWorked() {
        afterThePlay(room -> room.favourite = "radio_two");

        startSleep(sleep(LOUNGE_ONLY, List.of()));
        seconds(30);

        assertThat(news).contains("failed it did not start playing");
    }

    @Test
    void aStreamStillOnItsWayIsGivenAMinute() {
        afterThePlay(room -> room.playback = "TRANSITIONING");

        startSleep(sleep(LOUNGE_ONLY, List.of()));
        seconds(50);
        assertThat(news).noneMatch(entry -> entry.startsWith("failed"));
        seconds(20);

        assertThat(news).contains("failed it did not start playing");
    }

    @Test
    void aPlayThatFailsAfterAStopIsNotReported() {
        sonos.before = line -> {
            if (line.endsWith("/favourites/radio_one")) {
                sonos.before = other -> { };
                engine.stopSleep(USER);
            }
        };
        sonos.fail("/favourites/radio_one", FakeApi.Fault.OFFLINE, 1);

        startSleep(sleep(LOUNGE_ONLY, List.of()));
        minutes(2);

        assertThat(news).noneMatch(entry -> entry.startsWith("failed"));
    }

    @Test
    void aPausedRoomStillHoldingTheFavouriteIsPlayed() {
        sonos.playing("radio_one", 25, "lounge");
        sonos.room("lounge").playback = "PAUSED";

        sleeping();

        assertThat(sonos.done).containsExactly("play lounge [lounge]", RAMP);
    }

    @Test
    void aRoomPlayingOnItsOwnIsPlayedAgainToTakeInTheOthers() {
        sonos.playing("radio_one", 25, "lounge");

        startSleep(sleep(List.of("lounge", "bed1"), List.of()));
        seconds(10);

        assertThat(sonos.done).containsExactly("play lounge [lounge, bed1]", RAMP);
    }

    @Test
    void aRoomThatCannotBeReadIsStillPlayed() {
        sonos.listed = false;

        sleeping();

        assertThat(sonos.sent).contains("POST /v1/rooms/lounge/favourites/radio_one");
    }

    @Test
    void aStrangersGroupIsNotPlayedIntoBecauseOneOfItIsOffline() {
        sonos.group("lounge", "bed1", "study");
        sonos.room("bed1").online = false;

        sleeping();

        assertThat(sonos.room("study").playback).isNotEqualTo("PLAYING");
    }

    @Test
    void aFadeThatCouldNotBePostedIsNotPostedOverOtherMusic() {
        sonos.fail("/lounge/ramp", FakeApi.Fault.OFFLINE, 1);
        sonos.playing("radio_one", 25, "lounge");
        startSleep(sleep(LOUNGE_ONLY, List.of()));
        seconds(2);
        sonos.room("lounge").favourite = "radio_two";

        minutes(3);

        assertThat(applied("ramp ")).isEmpty();
    }

    @Test
    void aRefusedFadeIsPostedAgain() {
        sonos.fail("/lounge/ramp", FakeApi.Fault.OFFLINE, 1);

        startSleep(sleep(LOUNGE_ONLY, List.of()));
        seconds(30);

        assertThat(applied("ramp ")).containsExactly(RAMP);
    }

    @Test
    void aFadePostThatNeverArrivesIsPostedAgain() {
        sonos.fail("/lounge/ramp", FakeApi.Fault.NOTHING, 1);

        startSleep(sleep(LOUNGE_ONLY, List.of()));
        minutes(3);

        assertThat(applied("ramp ")).containsExactly(RAMP);
    }

    @Test
    void aFadeThatRanOutEarlyIsDone() {
        sleeping();

        sonos.endRamp(LOUNGE, "succeeded", null);
        minutes(40);

        assertThat(applied("ramp ")).containsExactly(RAMP);
        assertThat(applied("pause")).isEmpty();
        assertThat(alerts).isEmpty();
    }

    @Test
    void aFadeCancelledForAReasonNobodyChoseIsPostedAgain() {
        sleeping();

        sonos.cancel(LOUNGE, "shutting-down");
        minutes(1);

        assertThat(applied("ramp ")).containsExactly(RAMP, RAMP);
    }

    /** The fade is out of sight for a while, then fails once it can be seen again. */
    private void outOfSight(boolean unreachable) {
        sleeping();
        sonos.listed = false;
        sonos.followed();
        sonos.down = unreachable;
        minutes(4);
        sonos.down = false;
        sonos.listed = true;
        minutes(1);
        sonos.endRamp(LOUNGE, "failed", null);
        minutes(1);
    }

    @Test
    void aFadeNotShownButStillRunningIsNotGivenUp() {
        outOfSight(false);

        // It was not posted again while out of sight, so its one second chance is still there.
        assertThat(applied("ramp ")).containsExactly(RAMP, RAMP);
    }

    @Test
    void aFadeWhoseCommandCannotBeAskedAfterIsNotGivenUp() {
        outOfSight(true);

        assertThat(applied("ramp ")).containsExactly(RAMP, RAMP);
    }

    @Test
    void theVolumeShownFollowsTheFade() {
        sleeping();
        sonos.room("lounge").volume = 11;

        seconds(10);

        assertThat(progress).last().extracting(SessionView::volume).isEqualTo(11);
    }

    @Test
    void aSleepFoundAgainAfterItsEndStartsNoMusic() {
        store.failures = 0;
        sonos.fail("/favourites/radio_one", FakeApi.Fault.OFFLINE, 1);
        sonos.before = line -> {
            if (line.endsWith("/favourites/radio_one")) {
                sonos.before = other -> { };
                engine.shutdown();
            }
        };
        startSleep(sleep(LOUNGE_ONLY, List.of()));
        seconds(10);
        sim.clock.advance(Duration.ofMinutes(45));
        engine = engine();

        engine.resume();
        minutes(1);

        assertThat(applied("play")).isEmpty();
    }

    @Test
    void theEndActionComesAtTheEndWhenNoFadeIsThere() {
        sleeping();
        sonos.endRamp(LOUNGE, "failed", null);
        minutes(1);
        sonos.endRamp(LOUNGE, "failed", null);

        minutes(29);
        seconds(20);

        assertThat(applied("pause")).containsExactly("pause lounge");
    }
}
