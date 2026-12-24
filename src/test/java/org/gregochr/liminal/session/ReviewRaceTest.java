package org.gregochr.liminal.session;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

/** Between two sessions: each test holds a call on the wire while virtual time goes on. */
class ReviewRaceTest extends EngineFixture {

    private static final List<String> ONE = List.of("lounge");

    /** Holds the first request ending like this while the work runs. */
    private void holding(String end, Runnable work) {
        AtomicBoolean first = new AtomicBoolean(true);
        sonos.before = line -> {
            if (line.endsWith(end) && first.compareAndSet(true, false)) {
                work.run();
            }
        };
    }

    private static SleepPlan other(String room) {
        return new SleepPlan(USER + 1, List.of(room), "radio_one", List.of(), 30, "logarithmic");
    }

    @Test
    void aSleepStartedWhileTheLastOnesPauseIsOnTheWirePlaysAfterIt() {
        startSleep(sleep(ONE, List.of()));
        minutes(1);
        holding("/lounge/pause", () -> {
            engine.startSleep(sleep(ONE, List.of())).orElseThrow();
            seconds(10);
        });

        engine.stopSleep(USER);
        minutes(1);

        assertThat(sonos.room("lounge").playback).isEqualTo("PLAYING");
        assertThat(sonos.ramps).containsOnlyKeys(LOUNGE);
    }

    @Test
    void aStopSendsNothingToARoomANewerSessionHasTakenSinceItLooked() {
        startSleep(sleep(ONE, List.of()));
        minutes(1);
        AtomicBoolean first = new AtomicBoolean(true);
        sonos.before = line -> {
            // The commands are read after the room, and before the pause is sent.
            if (line.startsWith("GET /v1/commands") && first.compareAndSet(true, false)) {
                engine.startSleep(other("lounge")).orElseThrow();
            }
        };

        engine.stopSleep(USER);
        minutes(1);

        assertThat(first).isFalse();
        assertThat(applied("pause")).isEmpty();
    }

    @Test
    void aSecondSleepOfTheSameSecondHasAnIdOfItsOwn() {
        startSleep(sleep(ONE, List.of()));
        engine.stopSleep(USER);

        SessionId second = engine.startSleep(sleep(ONE, List.of())).orElseThrow();
        minutes(1);

        assertThat(second).isEqualTo(SessionId.sleep(USER, NOW.plusSeconds(1)));
        assertThat(store.saved).hasSize(2);
    }

    @Test
    void aPlayOnTheWireIsWaitedForByWhoeverTakesAnyRoomItNames() {
        List<String> early = new CopyOnWriteArrayList<>();
        holding("/lounge/favourites/radio_one", () -> {
            engine.startSleep(other("bed1")).orElseThrow();
            seconds(10);
            sonos.sent.stream().filter(line -> line.contains("/bed1/")).forEach(early::add);
        });

        startSleep(sleep(List.of("lounge", "bed1"), List.of()));
        minutes(1);

        assertThat(early).isEmpty();
        assertThat(sonos.sent).anyMatch(line -> line.contains("/bed1/"));
    }

    @Test
    void aWakesPlayOnTheWireIsWaitedForByWhoeverTakesAnyRoomItNames() {
        List<String> early = new CopyOnWriteArrayList<>();
        holding("/lounge/favourites/radio_one", () -> {
            engine.startSleep(other("bed1")).orElseThrow();
            seconds(10);
            sonos.sent.stream().filter(line -> line.contains("/bed1/")).forEach(early::add);
        });

        startWake(wake(List.of("lounge", "bed1"), List.of(), 40, 40, 0));
        minutes(1);

        assertThat(early).isEmpty();
        assertThat(sonos.sent).anyMatch(line -> line.contains("/bed1/"));
    }

    @Test
    void theMusicStillWaitsForAnOlderCallAfterTheLightsHaveWaitedForNothing() {
        List<String> early = new CopyOnWriteArrayList<>();
        holding("/lounge/favourites/radio_one", () -> {
            engine.startSleep(sleep(ONE, List.of(LAMPS))).orElseThrow();
            seconds(10);
            early.addAll(sonos.sent);
        });

        engine.startSleep(other("lounge"));
        minutes(1);

        assertThat(early).isEmpty();
        assertThat(sonos.sent).hasSizeGreaterThan(1);
    }

    @Test
    void anOlderCallThatDoesNotComeBackIsNotWaitedForForEver() {
        List<Integer> plays = new CopyOnWriteArrayList<>();
        holding("/lounge/ramp", () -> {
            engine.startWake(wake(ONE, List.of(), 40, 40, 0), sim.clock.instant().plus(Duration.ofMinutes(10)));
            seconds(14);
            plays.add(applied("play").size());
            seconds(2);
            plays.add(applied("play").size());
        });

        startSleep(sleep(ONE, List.of()));
        minutes(1);

        assertThat(plays).containsExactly(1, 2);
    }

    @Test
    void aStopWhileTheFirstSaveIsStuckEndsTheSleepAtOnce() {
        store.failures = 1000;
        startSleep(sleep(ONE, List.of()));
        seconds(5);

        engine.stopSleep(USER);
        seconds(5);

        assertThat(news).contains("ended SLEEP");
    }
}
