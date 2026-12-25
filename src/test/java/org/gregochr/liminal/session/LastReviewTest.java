package org.gregochr.liminal.session;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** One test for each fault the last review found, in the level music comes back at and in what a stop reaches. */
class LastReviewTest extends EngineFixture {

    private static final List<String> ONE = List.of("lounge");

    private static final List<String> BED_FIRST = List.of("bed1", "lounge");

    private void restart() {
        engine.shutdown();
        engine = engine();
        engine.resume();
        seconds(1);
    }

    /** The speaker loses its power, and what it was playing with it. */
    private void drop(String room) {
        sonos.room(room).online = false;
        sonos.room(room).playback = "STOPPED";
        sonos.ramps.clear();
    }

    private void favouritesAway() {
        sonos.favouritesLate = Duration.ofMinutes(5);
        sonos.restart();
    }

    @Test
    void anAlarmLostDuringItsFadeComesBackAtTheTargetOnceTheFadeWouldBeOver() {
        startWake(wake(ONE, List.of(), 10, 40, 5));
        minutes(1);
        drop("lounge");

        minutes(5);
        sonos.room("lounge").online = true;
        minutes(1);

        assertThat(sonos.room("lounge").playback).isEqualTo("PLAYING");
        assertThat(sonos.room("lounge").volume).isEqualTo(40);
    }

    @Test
    void theRoomThatIsLeftCarriesOnTheFadeAsItWasTurnedDown() {
        startWake(wake());
        minutes(5);
        sonos.room("lounge").volume = 5;
        seconds(20);

        drop("lounge");
        sonos.room("bed1").playback = "STOPPED";
        minutes(2);

        assertThat(sonos.room("bed1").playback).isEqualTo("PLAYING");
        // From 5 at the fifth minute to 40 at the twentieth, not the plan's 10 to 40.
        assertThat(sonos.room("bed1").volume).isBetween(8, 13);
    }

    @Test
    void aRoomHeldDownByItsCapDoesNotSetTheOthersLevel() {
        sonos.room("lounge").cap = 15;
        startWake(wake(List.of("lounge", "bed1"), List.of(), 10, 40, 1));
        minutes(3);

        sonos.room("lounge").playback = "STOPPED";
        sonos.room("bed1").playback = "STOPPED";
        minutes(2);

        assertThat(sonos.room("bed1").playback).isEqualTo("PLAYING");
        assertThat(sonos.room("bed1").volume).isEqualTo(40);
    }

    private void newerWakeTakesLoungeSlowly() {
        startSleep(sleep(BED_FIRST, List.of()));
        minutes(1);
        sonos.slow("/favourites/radio_one", 30);
        startWake(wake(ONE, List.of(), 10, 40, 20));
        seconds(2);
    }

    @Test
    void aStopPressedForARoomLeftBehindGoesOnWaitingForIt() {
        newerWakeTakesLoungeSlowly();

        engine.stopSleep(USER);
        minutes(2);

        assertThat(sonos.room("bed1").playback).isEqualTo("PAUSED");
        assertThat(alerts).isEmpty();
    }

    @Test
    void aStopTakenUpAfterARestartGoesOnWaitingForARoomLeftBehind() {
        newerWakeTakesLoungeSlowly();
        sonos.fail("/pause", FakeApi.Fault.OFFLINE, 2);
        engine.stopSleep(USER);
        sim.runNow();
        // The newer wake's play, once it is taken up again, is slow too.
        sonos.slow("/favourites/radio_one", 20);

        restart();
        minutes(2);

        assertThat(sonos.room("bed1").playback).isEqualTo("PAUSED");
    }

    @Test
    void aStopPressedStopsAnAlarmWhoseMusicCannotBeNamed() {
        startWake(wake(ONE, List.of(), 10, 40, 20));
        minutes(2);
        favouritesAway();
        seconds(10);

        engine.stopWake(USER, ALARM);
        seconds(20);

        assertThat(sonos.room("lounge").playback).isEqualTo("PAUSED");
    }

    @Test
    void aStopAfterASleepIsOverLeavesSoundThatCannotBeNamed() {
        startSleep(sleep(ONE, List.of()));
        minutes(40);
        favouritesAway();
        sonos.room("lounge").playback = "PLAYING";
        sonos.room("lounge").favourite = "radio_two";
        seconds(10);

        engine.stopSleep(USER);
        seconds(90);

        assertThat(sonos.room("lounge").playback).isEqualTo("PLAYING");
    }

    @Test
    void aSleepStartedOverMusicThatCannotBeNamedFadesItAndStopsIt() {
        favouritesAway();
        sonos.playing("radio_one", 20, "lounge");

        startSleep(sleep(ONE, List.of()));
        seconds(20);
        assertThat(sonos.ramps).containsOnlyKeys(LOUNGE);
        minutes(6);
        engine.stopSleep(USER);
        seconds(20);

        assertThat(sonos.room("lounge").playback).isEqualTo("PAUSED");
    }

    @Test
    void aSleepsFadeIsNotPostedAgainOverSoundThatCannotBeNamed() {
        startSleep(sleep(ONE, List.of()));
        minutes(1);
        favouritesAway();
        sonos.room("lounge").favourite = "radio_two";

        minutes(1);

        assertThat(sonos.ramps).isEmpty();
    }

    @Test
    void aStopOfTwoSleepsSaysItIsStoppingThoughTheOlderOnesRoomPlaysOtherMusic() {
        startSleep(sleep(ONE, List.of()));
        minutes(40);
        sonos.playing("radio_two", 20, "lounge");
        startSleep(sleep(List.of("bed1"), List.of()));
        minutes(1);
        sim.eager(" stop ");

        var outcome = engine.stopSleep(USER);
        seconds(20);

        assertThat(outcome.join()).isEqualTo(StopOutcome.STOPPING);
        assertThat(sonos.room("bed1").playback).isEqualTo("PAUSED");
    }
}
