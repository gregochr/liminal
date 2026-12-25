package org.gregochr.liminal.session;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** A wake looks after its music until its end. */
class WakeLossTest extends EngineFixture {

    private static final List<String> BOTH = List.of("lounge", "bed1");

    private void silence() {
        sonos.room("lounge").playback = "STOPPED";
        sonos.room("bed1").playback = "STOPPED";
    }

    @Test
    void musicThatDiesAfterItStartedIsStartedAgainAfterHalfAMinute() {
        startWake(wake());
        minutes(1);
        sonos.ramps.clear();
        silence();

        seconds(25);
        assertThat(applied("play")).hasSize(1);
        minutes(1);

        assertThat(applied("play")).hasSize(2);
        assertThat(applied("ramp ")).hasSize(2);
        assertThat(alerts).containsExactly("Wake-up music restarted");
    }

    @Test
    void aShortGapIsNotALoss() {
        startWake(wake());
        minutes(1);
        silence();
        seconds(20);
        sonos.room("lounge").playback = "PLAYING";
        minutes(2);

        assertThat(applied("play")).hasSize(1);
        assertThat(alerts).isEmpty();
    }

    @Test
    void musicStillOnItsWayIsNotLost() {
        startWake(wake());
        minutes(1);
        silence();
        sonos.room("lounge").playback = "TRANSITIONING";
        minutes(3);

        assertThat(applied("play")).hasSize(1);
    }

    @Test
    void aSecondUnexplainedStopEndsTheWake() {
        startWake(wake());
        minutes(1);
        silence();
        minutes(1);
        silence();

        minutes(30);

        assertThat(applied("play")).hasSize(2);
        assertThat(alerts).containsExactly("Wake-up music restarted", "Wake-up music stopped");
        assertThat(applied("volume")).isEmpty();
    }

    @Test
    void aWakeThatDoesNotRiseIsWatchedForTenMinutes() {
        startWake(wake(BOTH, List.of(), 40, 40, 0));
        minutes(9);
        silence();

        minutes(1);

        assertThat(applied("play")).hasSize(2);
        assertThat(alerts).containsExactly("Wake-up music restarted");
    }

    @Test
    void afterTenMinutesAWakeThatDoesNotRiseIsOver() {
        startWake(wake(BOTH, List.of(), 40, 40, 0));
        minutes(11);
        silence();

        minutes(5);

        assertThat(applied("play")).hasSize(1);
        assertThat(sim.alive()).isEmpty();
    }

    @Test
    void aShortFadeIsStillLookedAfterForTenMinutes() {
        startWake(wake(BOTH, List.of(), 10, 40, 2));
        minutes(8);
        silence();

        minutes(2);

        assertThat(applied("play")).hasSize(2);
    }

    @Test
    void theRoomThatIsLeftCarriesTheWakeOn() {
        startWake(wake());
        minutes(1);
        sonos.room("lounge").online = false;
        sonos.ramps.clear();
        sonos.room("bed1").playback = "STOPPED";

        minutes(2);

        assertThat(sonos.ramps).containsOnlyKeys(BED);
        assertThat(sonos.room("bed1").playback).isEqualTo("PLAYING");
        assertThat(alerts).contains("Wake-up music restarted");
    }

    @Test
    void anOlderSleepsFadeOnTheRoomIsCancelledByAPlayWithAVolume() {
        sonos.playing("radio_one", 30, "lounge", "bed1");
        startSleep(sleep());
        seconds(10);
        engine.shutdown();
        seconds(1);
        engine = engine();

        startWake(wake(BOTH, List.of(), 20, 20, 0));
        minutes(1);

        assertThat(applied("play lounge [lounge, bed1] 20")).hasSize(1);
        assertThat(sonos.ramps).isEmpty();
        assertThat(sonos.room("lounge").playback).isEqualTo("PLAYING");
    }

    @Test
    void aServiceThatDiesMidFadeIsToldWithinTwoMinutesOfAWake() {
        startWake(wake());
        minutes(1);
        sonos.down = true;

        seconds(100);
        assertThat(alerts).isEmpty();
        seconds(60);

        assertThat(alerts).containsExactly("Cannot check the music");
    }

    @Test
    void aServiceThatDiesMidFadeIsToldAfterTenMinutesOfASleep() {
        startSleep(sleep(List.of("lounge"), List.of()));
        minutes(1);
        sonos.down = true;

        minutes(9);
        assertThat(alerts).isEmpty();
        minutes(2);

        assertThat(alerts).containsExactly("Cannot check the music");
    }

    @Test
    void trackingDoesNotOutliveTheFadesEndWithoutAFreshRead() {
        startSleep(sleep(List.of("lounge"), List.of()));
        minutes(1);
        sonos.down = true;
        sonos.restart();
        minutes(32);
        sonos.down = false;
        minutes(1);

        assertThat(applied("pause")).containsExactly("pause lounge");
    }

    @Test
    void aWakesFadeThatCannotBePostedIsToldAfterAMinute() {
        sonos.fail("/ramp", FakeApi.Fault.OFFLINE, 1000);
        startWake(wake(BOTH, List.of(), 10, 40, 20));

        seconds(50);
        assertThat(alerts).isEmpty();
        seconds(30);

        assertThat(alerts).containsExactly("Fade did not start");
    }

    @Test
    void stillTryingIsSaidAfterAMinuteEvenWhileACallIsSettling() {
        sonos.slow("/favourites/radio_one", 85);
        sonos.fail("/favourites/radio_one", FakeApi.Fault.LOST, 1);

        startWake(wake(BOTH, List.of(), 10, 40, 20));
        seconds(62);

        assertThat(alerts).containsExactly("Wake-up still trying");
    }

    @Test
    void aPlayThatAnsweredIsGivenItsTimeBeforeTheDeadline() {
        sonos.after = line -> {
            if (line.contains("favourites")) {
                silence();
            }
        };
        // Plays go out every 20 s: the one at 580 still has time left when the deadline passes at 590.
        engine.startWake(wake(BOTH, List.of(), 10, 40, 20), NOW.plusSeconds(590));
        seconds(595);
        sonos.after = line -> { };
        sonos.room("lounge").playback = "PLAYING";
        minutes(1);

        assertThat(alerts).containsExactly("Wake-up still trying");
        assertThat(applied("ramp ")).hasSize(1);
    }
}
