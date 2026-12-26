package org.gregochr.liminal.session;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

/** What a person who has pressed Stop is told and left with, where mutation testing found it not held. */
class StopSurvivorsTest extends EngineFixture {

    private static final List<String> ONE = List.of("lounge");

    private static final List<String> TWO = List.of("lounge", "bed1");

    @Test
    void theStopOfALightAloneSaysAtOnceThatItIsStopping() {
        startSleep(sleep(List.of(), List.of(LAMPS)));
        minutes(1);
        hue.slow("/off", 8);

        CompletableFuture<StopOutcome> outcome = engine.stopSleep(USER);
        seconds(1);

        assertThat(outcome).isCompletedWithValue(StopOutcome.STOPPING);
    }

    @Test
    void aStopThatLeftOneRoomsOtherMusicSaysSoThoughTheNextWasQuiet() {
        startSleep(sleep(TWO, List.of()));
        minutes(1);
        sonos.playing("radio_two", 20, "lounge");
        sonos.group("bed1");
        sonos.room("bed1").playback = "PAUSED";
        seconds(5);

        CompletableFuture<StopOutcome> outcome = engine.stopSleep(USER);
        seconds(30);

        assertThat(outcome).isCompletedWithValue(StopOutcome.OTHER_MUSIC);
    }

    @Test
    void aStopPressedWhileTheDatabaseIsDownIsSavedAsSoonAsItIsTried() {
        store.failures = 1;
        startSleep(sleep(ONE, List.of()));
        seconds(3);

        engine.stopSleep(USER);
        seconds(1);

        assertThat(store.get(SLEEP_KEY)).isNotNull();
        assertThat(store.get(SLEEP_KEY).getStoppedAt()).isNotNull();
    }

    @Test
    void aPauseThatFailedIsSentAgain() {
        startSleep(sleep(ONE, List.of()));
        minutes(1);
        sonos.fail("/pause", FakeApi.Fault.FAILS, 1);

        engine.stopSleep(USER);
        seconds(20);

        assertThat(sonos.room("lounge").playback).isEqualTo("PAUSED");
    }

    @Test
    void theLightsThatCannotBeReadAreToldOfThoughThereIsNoMusic() {
        startSleep(sleep(List.of(), List.of(LAMPS)));
        minutes(1);
        hue.down = true;

        minutes(15);

        assertThat(alerts).containsExactly("Cannot check the lights");
    }

    @Test
    void aPauseThatFailedAfterTheFadeWasOverIsSentAgain() {
        startWake(wake(ONE, List.of(), 10, 40, 20));
        minutes(25);
        sonos.fail("/pause", FakeApi.Fault.FAILS, 1);

        engine.stopWake(USER, ALARM);
        seconds(20);

        assertThat(sonos.room("lounge").playback).isEqualTo("PAUSED");
    }

    @Test
    void theLightsOfANewWakeWaitForTheOlderStopsOffToReturn() {
        startSleep(sleep(List.of(), List.of(LAMPS)));
        minutes(1);
        hue.slow("/off", 8);
        engine.stopSleep(USER);
        seconds(1);
        Instant pressed = sim.clock.instant();
        List<Instant> set = new CopyOnWriteArrayList<>();
        hue.before = line -> {
            if (line.endsWith("/light")) {
                set.add(sim.clock.instant());
            }
        };

        startWake(wake(List.of(), List.of(LAMPS), 40, 40, 20));
        seconds(30);

        assertThat(set).isNotEmpty().allMatch(at -> !at.isBefore(pressed.plusSeconds(7)));
    }

    @Test
    void theLightsOfANewWakeAreNotReadUntilTheOlderStopsOffHasReturned() {
        startSleep(sleep(List.of(), List.of(LAMPS)));
        minutes(1);
        hue.slow("/off", 8);
        engine.stopSleep(USER);
        seconds(1);
        Instant pressed = sim.clock.instant();
        List<Instant> read = new CopyOnWriteArrayList<>();
        hue.before = line -> read.add(sim.clock.instant());

        startWake(wake(List.of(), List.of(LAMPS), 10, 40, 20));
        seconds(30);

        assertThat(read).isNotEmpty().allMatch(at -> !at.isBefore(pressed.plusSeconds(7)));
    }

    @Test
    void anOlderCallThatHangsIsWaitedForOnceAndNoMore() {
        startSleep(sleep(List.of(), List.of(LAMPS)));
        minutes(1);
        hue.before = line -> {
            if (line.endsWith("/off")) {
                sim.hold(Duration.ofSeconds(60));
            }
        };
        engine.stopSleep(USER);
        seconds(1);
        Instant taken = sim.clock.instant();
        List<Instant> set = new CopyOnWriteArrayList<>();
        hue.after = line -> {
            if (line.endsWith("/light")) {
                set.add(sim.clock.instant());
            }
        };

        startWake(wake(List.of(), List.of(LAMPS), 40, 40, 20));
        seconds(40);

        assertThat(set).isNotEmpty();
        assertThat(set.get(0)).isBetween(taken.plusSeconds(15), taken.plusSeconds(20));
    }

    @Test
    void soundThatCannotBeNamedIsNotTakenForQuietByAStop() {
        startSleep(sleep(ONE, List.of()));
        minutes(1);
        sonos.playing(null, 20, "lounge");
        seconds(5);

        engine.stopSleep(USER);
        seconds(90);

        assertThat(alerts).containsExactly("Could not stop");
    }

    @Test
    void aLightANewerSessionTakesAsItIsStoppedIsNotSaidNotToHaveStopped() {
        startSleep(sleep(ONE, List.of(LAMPS)));
        minutes(1);
        AtomicBoolean once = new AtomicBoolean();
        hue.before = line -> {
            if ("GET /v1/state".equals(line) && once.compareAndSet(false, true)) {
                startWake(wake(List.of(), List.of(LAMPS), 10, 40, 20));
            }
        };

        engine.stopSleep(USER);
        minutes(2);

        assertThat(once).isTrue();
        assertThat(alerts).isEmpty();
    }

    @Test
    void aSessionThatHasLostEverythingIsNotShownWhileItsThreadsEnd() {
        startSleep(sleep(ONE, List.of()));
        minutes(1);

        startWake(wake(ONE, List.of(), 10, 40, 20));

        assertThat(engine.shown(USER)).extracting(shown -> shown.view().id().kind())
            .containsExactly(SessionKind.WAKE);
    }
}
