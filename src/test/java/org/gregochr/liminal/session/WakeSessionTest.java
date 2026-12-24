package org.gregochr.liminal.session;

import org.gregochr.liminal.model.WakeRun;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class WakeSessionTest extends EngineFixture {

    private static final String PLAY = "play lounge [lounge, bed1] 10";

    private static final String RAMP = "ramp rooms/lounge " + WAKE_KEY;

    @Test
    void theMusicIsStartedOnceAndFadedUpOnceItPlays() {
        startWake(wake());
        minutes(2);

        assertThat(sonos.done).containsExactly(PLAY, RAMP);
        assertThat(hue.done).containsExactly("ramp rooms/lamps " + WAKE_KEY);
        FakeApi.Ramp music = sonos.ramps.get(LOUNGE);
        assertThat(music.from).isEqualByComparingTo(BigDecimal.TEN);
        assertThat(music.to).isEqualByComparingTo(BigDecimal.valueOf(40));
        assertThat(music.curve).isEqualTo("wake");
        assertThat(music.durationMs).isEqualTo(1_200_000);
        assertThat(music.thenOff).isFalse();
        FakeApi.Ramp light = hue.ramps.get(LAMPS);
        assertThat(light.curve).isEqualTo("wake");
        assertThat(light.from).isEqualByComparingTo(BigDecimal.TEN);
        assertThat(light.to).isEqualByComparingTo(BigDecimal.valueOf(40));
        assertThat(light.thenOff).isFalse();
        assertThat(phases).containsExactly(WakeRun.Phase.RUNNING);
        assertThat(alerts).isEmpty();
    }

    @Test
    void afterTheFadeTheMusicPlaysOnAndTheSessionIsOver() {
        startWake(wake());
        minutes(25);

        assertThat(sonos.room("bed1").playback).isEqualTo("PLAYING");
        assertThat(sonos.room("bed1").volume).isEqualTo(40);
        assertThat(sim.alive()).isEmpty();
        assertThat(news).containsExactly("started WAKE", "ended WAKE");
        assertThat(engine.sessions(USER)).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(value = FakeApi.Fault.class, names = {"OFFLINE", "UNKNOWN_KEY", "STALE", "FULL", "FAILS", "LOST",
        "NOTHING"})
    void aPlayThatGoesWrongTwiceStillPlaysAndOnlyOnce(FakeApi.Fault fault) {
        sonos.fail("favourites/radio_one", fault, fault == FakeApi.Fault.LOST ? 1 : 2);

        startWake(wake());
        minutes(3);

        assertThat(applied("play")).containsExactly(PLAY);
        assertThat(applied("ramp ")).containsExactly(RAMP);
    }

    @Test
    void aPlayThatFinishesAfterTheWaitIsNotSentAgain() {
        sonos.slow("/favourites/radio_one", 25);

        startWake(wake());
        minutes(2);

        assertThat(sonos.sent).filteredOn(line -> line.contains("favourites")).hasSize(1);
        assertThat(applied("play")).containsExactly(PLAY);
        assertThat(applied("ramp ")).containsExactly(RAMP);
    }

    @Test
    void aSucceededPlayIsGivenTwentySecondsToShowAsPlaying() {
        sonos.after = line -> {
            if (line.contains("favourites")) {
                sonos.room("lounge").playback = "TRANSITIONING";
            }
        };

        startWake(wake());
        seconds(18);

        assertThat(applied("play")).hasSize(1);
        seconds(20);
        assertThat(applied("play")).hasSize(2);
    }

    @Test
    void theSameFavouritePlayingQuietlyInOneRoomIsNotAWake() {
        sonos.playing("radio_one", 3, "lounge");

        startWake(wake(List.of("lounge"), List.of(), 10, 40, 20));
        minutes(1);

        assertThat(applied("play")).containsExactly("play lounge [lounge] 10");
    }

    @Test
    void theFavouriteAlreadyLoudEnoughInTheChosenRoomsIsAWake() {
        sonos.playing("radio_one", 25, "lounge", "bed1");

        startWake(wake());
        minutes(1);

        assertThat(applied("play")).isEmpty();
        assertThat(applied("ramp ")).containsExactly(RAMP);
    }

    @Test
    void aRoomCappedBelowTheStartLevelCountsAsLoudEnough() {
        sonos.room("bed1").cap = 5;
        sonos.playing("radio_one", 25, "lounge", "bed1");
        sonos.room("bed1").volume = 5;

        startWake(wake());
        minutes(1);

        assertThat(applied("play")).isEmpty();
    }

    @Test
    void anythingElsePlayingOrAnotherGroupIsNotAWake() {
        sonos.playing("radio_two", 25, "lounge", "bed1");

        startWake(wake());
        minutes(1);

        assertThat(applied("play")).containsExactly(PLAY);
    }

    @Test
    void aWiderGroupIsNotAWake() {
        sonos.playing("radio_one", 25, "lounge", "bed1", "study");

        startWake(wake());
        minutes(1);

        assertThat(applied("play")).containsExactly(PLAY);
        assertThat(sonos.room("lounge").members).containsExactly("bed1", "lounge");
    }

    @Test
    void aMutedRoomIsUnmutedAndTheFavouritePlayed() {
        sonos.playing("radio_one", 25, "lounge", "bed1");
        sonos.room("bed1").muted = true;

        startWake(wake());
        minutes(1);

        assertThat(sonos.done).containsSubsequence("unmute bed1", PLAY, RAMP);
        assertThat(applied("unmute")).containsExactly("unmute bed1");
    }

    @Test
    void theFirstRoomOfflineLeavesTheOthersToWake() {
        sonos.room("lounge").online = false;

        startWake(wake());
        minutes(1);

        assertThat(applied("play")).containsExactly("play bed1 [bed1] 10");
        assertThat(applied("ramp ")).containsExactly("ramp rooms/bed1 " + WAKE_KEY);
        assertThat(alerts).containsExactly("Wake-up rooms missing");
    }

    @Test
    void anotherRoomOfflineIsLeftOutAndLeftAloneWhenItReturns() {
        sonos.room("bed1").online = false;

        startWake(wake());
        minutes(1);
        sonos.room("bed1").online = true;
        minutes(1);

        assertThat(applied("play")).containsExactly("play lounge [lounge] 10");
        assertThat(alerts).containsExactly("Wake-up rooms missing");
    }

    @Test
    void withNoRoomOnlineItWaitsAndSaysSoAtSixtySeconds() {
        sonos.room("lounge").online = false;
        sonos.room("bed1").online = false;

        startWake(wake());
        seconds(55);
        assertThat(alerts).containsExactly("Wake-up rooms missing");
        seconds(10);
        assertThat(alerts).containsExactly("Wake-up rooms missing", "Wake-up still trying");
        sonos.room("lounge").online = true;
        minutes(1);

        assertThat(applied("play")).containsExactly("play lounge [lounge] 10");
    }

    @Test
    void itGivesUpAtTheDeadlineAndSaysSoWhileTheLightsStillRise() {
        sonos.down = true;

        startWake(wake());
        seconds(599);
        assertThat(alerts).containsExactly("Wake-up still trying");
        seconds(2);

        assertThat(alerts).containsExactly("Wake-up still trying", "Wake-up failed");
        assertThat(phases).containsExactly(WakeRun.Phase.FAILED);
        assertThat(hue.done).containsExactly("ramp rooms/lamps " + WAKE_KEY);
    }

    @Test
    void anAlertThatFailsDoesNotStopTheRetries() {
        SessionEngine silent = new SessionEngine(ports, (userId, title, body) -> {
            throw new IllegalStateException("push failed");
        }, new SessionObserver() {
        }, plansOfNothing());
        engine = silent;
        sonos.fail("favourites/radio_one", FakeApi.Fault.OFFLINE, 6);

        startWake(wake());
        minutes(3);

        assertThat(applied("play")).containsExactly(PLAY);
    }

    private static SessionPlans plansOfNothing() {
        return new SessionPlans() {
            @Override
            public Optional<SleepPlan> sleep(long userId) {
                return Optional.empty();
            }

            @Override
            public Optional<WakePlan> wake(long alarmId, Instant firedAt) {
                return Optional.empty();
            }
        };
    }

    @Test
    void lightsThatFailNeverHoldUpTheMusic() {
        hue.down = true;

        startWake(wake());
        seconds(3);

        assertThat(sonos.done).containsExactly(PLAY, RAMP);
        minutes(11);
        assertThat(alerts).contains("Lights did not start");
        assertThat(phases).containsExactly(WakeRun.Phase.FAILED);
    }

    @Test
    void lightsAreRetriedUntilTheyStart() {
        hue.fail("/ramp", FakeApi.Fault.OFFLINE, 3);

        startWake(wake());
        minutes(2);

        assertThat(hue.done).containsExactly("ramp rooms/lamps " + WAKE_KEY);
        assertThat(alerts).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"40,40,20", "10,40,0", "50,40,20"})
    void aWakeThatDoesNotRiseSetsTheLevelAndPostsNoFade(int start, int target, int minutes) {
        hue.fail("/light", FakeApi.Fault.OFFLINE, 1);

        startWake(wake(List.of("lounge"), List.of(LAMPS), start, target, minutes));
        minutes(1);

        assertThat(hue.done).containsExactly("light rooms/lamps " + start);
        assertThat(applied("ramp ")).isEmpty();
        assertThat(phases).containsExactly(WakeRun.Phase.RUNNING);
    }

    @Test
    void aLevelThatCannotBeSetByTheDeadlineIsReported() {
        hue.down = true;

        startWake(wake(List.of(), List.of(LAMPS), 40, 40, 0));
        minutes(11);

        assertThat(alerts).containsExactly("Lights did not start");
        assertThat(phases).containsExactly(WakeRun.Phase.FAILED);
    }

    @Test
    void progressShowsTheVolumeAndTheFadesTimes() {
        startWake(wake());
        minutes(1);

        assertThat(progress).last().satisfies(view -> {
            assertThat(view.volume()).isEqualTo(10);
            assertThat(view.startAt()).isEqualTo(NOW.plusSeconds(2));
            assertThat(view.endAt()).isEqualTo(NOW.plusSeconds(1202));
        });
        assertThat(engine.sessions(USER)).hasSize(1);
        assertThat(engine.sessions(USER + 1)).isEmpty();
    }
}
