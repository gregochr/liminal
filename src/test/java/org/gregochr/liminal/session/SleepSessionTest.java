package org.gregochr.liminal.session;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SleepSessionTest extends EngineFixture {

    private static final String PLAY = "play lounge [lounge, bed1]";

    private static final String RAMP = "ramp rooms/lounge " + SLEEP_KEY;

    @Test
    void theFavouriteIsPlayedWithoutAVolumeAndFadedToAPause() {
        startSleep(sleep());
        seconds(3);

        assertThat(sonos.done).containsExactly(PLAY, RAMP);
        FakeRamp music = sonos.ramps.get(LOUNGE);
        assertThat(music.curve).isEqualTo("logarithmic");
        assertThat(music.from).isNull();
        assertThat(music.to).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(music.durationMs).isEqualTo(1_800_000);
        assertThat(music.thenOff).isTrue();
        FakeRamp light = hue.ramps.get(LAMPS);
        assertThat(light.key).isEqualTo(DUSK_KEY);
        assertThat(light.curve).isEqualTo("cubic");
        assertThat(light.from).isNull();
        assertThat(light.to).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(light.mirekFrom).isEqualTo(222);
        assertThat(light.mirekTo).isEqualTo(500);
        assertThat(light.durationMs).isEqualTo(2_400_000);
        assertThat(light.thenOff).isTrue();
        assertThat(news).containsExactly("started SLEEP");
    }

    @Test
    void itEndsWhenBothFadesHave() {
        startSleep(sleep());
        minutes(35);
        assertThat(news).containsExactly("started SLEEP");
        minutes(6);

        assertThat(news).containsExactly("started SLEEP", "ended SLEEP");
        assertThat(sonos.room("lounge").playback).isEqualTo("PAUSED");
        assertThat(hue.groups.get(LAMPS).on).isFalse();
        assertThat(sim.alive()).isEmpty();
        assertThat(alerts).isEmpty();
    }

    @Test
    void musicAlreadyPlayingInExactlyTheRoomsIsNotStartedAgain() {
        sonos.playing("radio_two", 25, "lounge", "bed1");

        startSleep(sleep());
        seconds(1);

        assertThat(sonos.done).containsExactly(RAMP);
    }

    @Test
    void musicPlayingInAnotherSetOfRoomsIsRegroupedByPlaying() {
        sonos.playing("radio_two", 25, "lounge", "bed1", "study");

        startSleep(sleep());
        seconds(3);

        assertThat(sonos.done).containsExactly(PLAY, RAMP);
    }

    @Test
    void anOfflineRoomIsLeftOut() {
        sonos.room("lounge").online = false;

        startSleep(sleep());
        seconds(3);

        assertThat(sonos.done).containsExactly("play bed1 [bed1]", "ramp rooms/bed1 " + SLEEP_KEY);
    }

    @Test
    void withNoRoomOnlineTheSleepFailsAndTheLightsStillFade() {
        sonos.room("lounge").online = false;
        sonos.room("bed1").online = false;

        startSleep(sleep());
        seconds(1);

        assertThat(news).containsExactly("started SLEEP", "failed no room is online");
        assertThat(sonos.sent).isEmpty();
        assertThat(hue.ramps).containsKey(LAMPS);
    }

    @ParameterizedTest
    @EnumSource(value = FakeApi.Fault.class, names = {"OFFLINE", "UNKNOWN_KEY", "STALE", "FULL", "FAILS"})
    void aPlayThatFailsIsNotTriedAgainAndNothingFades(FakeApi.Fault fault) {
        sonos.fail("favourites/radio_one", fault, 1);

        startSleep(sleep());
        minutes(2);

        assertThat(news).contains("started SLEEP").anyMatch(line -> line.startsWith("failed "));
        assertThat(sonos.sent).hasSize(1);
        assertThat(sonos.ramps).isEmpty();
        assertThat(hue.ramps).containsKey(LAMPS);
    }

    @Test
    void aPlayWhoseAnswerIsLostIsSeenToPlayAndFaded() {
        sonos.fail("favourites/radio_one", FakeApi.Fault.LOST, 1);

        startSleep(sleep());
        minutes(2);

        assertThat(sonos.done).containsExactly(PLAY, RAMP);
    }

    @Test
    void aPlayThatNeverShowsAsPlayingFails() {
        sonos.after = line -> {
            if (line.contains("favourites")) {
                sonos.room("lounge").playback = "STOPPED";
            }
        };

        startSleep(sleep());
        seconds(19);
        assertThat(news).containsExactly("started SLEEP");
        seconds(3);

        assertThat(news).containsExactly("started SLEEP", "failed it did not start playing");
        assertThat(sonos.ramps).isEmpty();
    }

    @Test
    void aFailedLightNeverStopsTheMusic() {
        hue.fail("/ramp", FakeApi.Fault.OFFLINE, 1000);

        startSleep(sleep());
        seconds(3);

        assertThat(sonos.done).containsExactly(PLAY, RAMP);
        minutes(45);
        assertThat(hue.done).containsExactly("off rooms/lamps");
    }

    @Test
    void aFadeThatOutlastsTheWaitForItsAnswerIsInstalledOnce() {
        sonos.slow("/ramp", 25);

        startSleep(sleep());
        minutes(2);

        assertThat(sonos.sent).filteredOn(line -> line.endsWith("/ramp")).hasSize(1);
        assertThat(applied("ramp ")).containsExactly(RAMP);
        assertThat(alerts).isEmpty();
    }

    @Test
    void aFadeWhoseAnswerIsLostIsInstalledOnce() {
        sonos.fail("/ramp", FakeApi.Fault.LOST, 1);

        startSleep(sleep());
        minutes(2);

        assertThat(sonos.sent).filteredOn(line -> line.endsWith("/ramp")).hasSize(1);
        assertThat(applied("ramp ")).containsExactly(RAMP);
    }

    @Test
    void aFadeThatCannotBePostedIsSaidTriedUntilItsEndAndThenEndsWhereItShouldHave() {
        sonos.fail("/ramp", FakeApi.Fault.OFFLINE, 1000);

        startSleep(sleep());
        minutes(29);
        assertThat(sonos.sent).filteredOn(line -> line.endsWith("/ramp")).hasSizeGreaterThan(100);
        assertThat(alerts).containsExactly("Fade did not start");
        assertThat(applied("pause")).isEmpty();
        minutes(2);

        assertThat(applied("pause")).containsOnlyOnce("pause lounge").isSubsetOf("pause lounge", "pause bed1");
    }

    @Test
    void lightsAloneShowTheirOwnFade() {
        startSleep(sleep(List.of(), List.of(LAMPS)));
        seconds(6);

        assertThat(sonos.sent).isEmpty();
        assertThat(progress).last().satisfies(view -> assertThat(view.endAt()).isEqualTo(NOW.plusSeconds(2400)));
    }

    @Test
    void aNewerSessionTakesItsRoomAndTheOlderPausesTheRoomItIsLeftWith() {
        startSleep(sleep());
        seconds(1);
        List<String> before = List.copyOf(sonos.sent);

        startWake(wake(List.of("bed1"), List.of(), 10, 40, 20));
        minutes(45);

        assertThat(sonos.sent).startsWith(before.toArray(String[]::new));
        assertThat(applied("pause")).containsExactly("pause lounge");
        assertThat(news).containsSubsequence("started SLEEP", "started WAKE");
    }
}
