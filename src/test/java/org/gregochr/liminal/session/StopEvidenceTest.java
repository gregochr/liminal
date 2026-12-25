package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.HueGroup;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** A stop reads who acted from what was saved, and keeps what it still has to quieten. */
class StopEvidenceTest extends EngineFixture {

    private static final List<String> ONE = List.of("lounge");

    private void shutDownFor(Duration away) {
        engine.shutdown();
        sim.run(away);
    }

    private void startAgain() {
        engine = engine();
        engine.resume();
        seconds(1);
    }

    private void putOn(String favourite) {
        sonos.room("lounge").favourite = favourite;
        sonos.room("lounge").playback = "PLAYING";
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aStopSaysItIsStoppingThoughItsFirstRoomIsQuietBeforeTheNextIsAskedAbout(boolean first) {
        sonos.playing("radio_one", 20, "bed1");
        // Nothing has been sent yet, so the quiet room's thread has its answer at once.
        startSleep(sleep());
        if (first) {
            sim.eager(" stop ");
        }

        var outcome = engine.stopSleep(USER);
        seconds(20);

        assertThat(outcome.join()).isEqualTo(StopOutcome.STOPPING);
    }

    @Test
    void aRoomAPersonHasPausedAndPlayedSinceARefusedPauseIsLeftPlaying() {
        startSleep(sleep(ONE, List.of()));
        minutes(1);
        sonos.fail("/pause", FakeApi.Fault.STALE, 1);
        engine.stopSleep(USER);
        sim.runNow();
        seconds(1);

        sonos.other(LOUNGE, "pause", FakeApi.JSON.createObjectNode());
        putOn("radio_one");
        seconds(20);

        assertThat(sonos.room("lounge").playback).isEqualTo("PLAYING");
    }

    @Test
    void aStopTakenUpAfterARestartLeavesWhatAPersonHasSinceChosen() {
        startSleep(sleep(ONE, List.of()));
        minutes(1);
        sonos.fail("/pause", FakeApi.Fault.OFFLINE, 2);
        engine.stopSleep(USER);
        sim.runNow();
        shutDownFor(Duration.ofSeconds(20));
        sonos.other(LOUNGE, "pause", FakeApi.JSON.createObjectNode());
        putOn("radio_one");

        startAgain();
        seconds(30);

        assertThat(sonos.room("lounge").playback).isEqualTo("PLAYING");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aLightRaisedSinceARefusedOffIsLeftOnlyOnceOurFadeHasLeftIt(boolean fadeEnded) {
        startSleep(sleep());
        minutes(1);
        hue.fail("/off", FakeApi.Fault.STALE, 1);
        engine.stopSleep(USER);
        sim.runNow();

        hue.groups.get(LAMPS).brightness = new java.math.BigDecimal("100");
        if (fadeEnded) {
            hue.cancel(LAMPS, "external-change");
        } else {
            // Our own fade is still on the light, and holds it higher than it was.
            hue.ramps.get(LAMPS).from = new java.math.BigDecimal("100");
            hue.ramps.get(LAMPS).to = new java.math.BigDecimal("100");
        }
        seconds(30);

        assertThat(hue.groups.get(LAMPS).on).isEqualTo(fadeEnded);
    }

    @Test
    void aStopUnderWayKeepsTheRoomANewerSessionLeaves() {
        startSleep(sleep());
        minutes(1);
        sonos.fail("/pause", FakeApi.Fault.OFFLINE, 2);
        engine.stopSleep(USER);
        sim.runNow();
        // The newer session's play is slow: the old group stands for a while.
        sonos.slow("/favourites/radio_one", 10);

        startWake(wake(ONE, List.of(), 10, 40, 20));
        minutes(1);

        assertThat(sonos.room("bed1").playback).isEqualTo("PAUSED");
    }

    @Test
    void aRoomLeftBehindIsNotWaitedForOnceTheNewerMusicIsGivenUp() {
        startSleep(sleep());
        minutes(1);
        sonos.room("bed1").online = false;
        sonos.fail("/favourites/radio_two", FakeApi.Fault.OFFLINE, 1_000);

        startWake(new WakePlan(USER, ALARM, NOW, ONE, "radio_two", List.of(HueGroup.parse(LAMPS)),
            new WakePlan.Levels(10, 40, 60)));
        minutes(20);

        // The newer lights go on: the room is waited for only while its music is starting.
        assertThat(alerts).contains("Wake-up failed", "Could not stop");
    }
}
