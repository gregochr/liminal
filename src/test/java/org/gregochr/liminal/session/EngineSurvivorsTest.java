package org.gregochr.liminal.session;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

/** Behaviours of starting, taking up and stopping that mutation testing found nothing to hold in place. */
class EngineSurvivorsTest extends EngineFixture {

    private static final List<String> ONE = List.of("lounge");

    private static final List<String> TWO = List.of("lounge", "bed1");

    private void restartAfter(Duration away) {
        engine.shutdown();
        sim.run(away);
        engine = engine();
        engine.resume();
    }

    /** Whether a stop of the music is at its look for what a person has done. */
    private static boolean stopping() {
        return Thread.getAllStackTraces().entrySet().stream()
            .filter(thread -> thread.getKey().getName().contains(" stop sonos:"))
            .anyMatch(thread -> Arrays.stream(thread.getValue())
                .anyMatch(frame -> "chosenSince".equals(frame.getMethodName())));
    }

    @Test
    void anEngineThatIsShutDownSaysNothingOfAWakesSave() {
        engine.shutdown();

        assertThat(engine.startWake(wake(), NOW.plus(SessionEngine.DEADLINE))).isNotDone();
    }

    @Test
    void aWakeOfLightsAloneIsGoneOnWithAfterItsDeadlineForMusic() {
        startWake(wake(List.of(), List.of(LAMPS), 10, 40, 20));
        minutes(1);

        restartAfter(Duration.ofMinutes(12));
        seconds(10);

        assertThat(alerts).isEmpty();
        assertThat(store.get(WAKE_KEY).getEndedAt()).isNull();
    }

    @Test
    void aSessionStoppedAndOverKeepsWhenItEnded() {
        startSleep(sleep(ONE, List.of()));
        minutes(1);
        engine.stopSleep(USER);
        minutes(1);
        Instant ended = store.get(SLEEP_KEY).getEndedAt();

        restartAfter(Duration.ofMinutes(10));
        minutes(1);

        assertThat(store.get(SLEEP_KEY).getEndedAt()).isEqualTo(ended);
    }

    @Test
    void aStopPressedBeforeTheSessionsWereReadIsSavedWhateverItsCallsComeTo() {
        startSleep(sleep(ONE, List.of(LAMPS)));
        minutes(1);
        engine.shutdown();
        engine = engine();
        store.failures = 1;
        engine.resume();
        engine.stopSleep(USER);
        sonos.fail("/pause", FakeApi.Fault.OFFLINE, 10_000);
        hue.fail("/off", FakeApi.Fault.OFFLINE, 10_000);

        seconds(20);

        assertThat(store.get(SLEEP_KEY).getStoppedAt()).isNotNull();
    }

    @Test
    void aRoomOfASleepThatIsOverIsNotPausedWhenANewerOneTakesItsOtherRoom() {
        startSleep(sleep(TWO, List.of()));
        minutes(41);
        sonos.playing("radio_one", 20, "lounge", "bed1");
        int paused = applied("pause").size();

        startSleep(sleep(ONE, List.of()));
        minutes(1);

        assertThat(applied("pause")).hasSize(paused);
    }

    @Test
    void aNewSleepWhosePlayIsAnsweredStaleSaysSoAtOnce() {
        sonos.fail("/favourites/radio_one", FakeApi.Fault.STALE, 1);

        startSleep(sleep(ONE, List.of()));
        seconds(5);

        assertThat(news).contains("failed stale");
    }

    @Test
    void aSleepThatCannotBeSavedForAMinuteSaysItIsStillTrying() {
        AtomicBoolean hung = new AtomicBoolean(true);
        store.before = () -> {
            if (hung.get()) {
                sim.hold(Duration.ofMinutes(3));
                hung.set(false);
            }
        };

        startSleep(sleep(ONE, List.of()));
        seconds(90);

        assertThat(alerts).containsExactly("Sleep timer still trying");
    }

    @Test
    void aRoomANewerSessionTakesAsItIsStoppedIsNotSaidNotToHaveStopped() {
        startSleep(sleep(ONE, List.of(LAMPS)));
        minutes(1);
        AtomicBoolean once = new AtomicBoolean();
        // Taken once the stop has judged the room, before its pause; the older session keeps its lights and lives on.
        sonos.before = line -> {
            if (line.startsWith("GET /v1/commands") && stopping() && once.compareAndSet(false, true)) {
                startWake(wake(ONE, List.of(), 10, 40, 20));
            }
        };

        engine.stopSleep(USER);
        minutes(2);

        assertThat(once).isTrue();
        assertThat(alerts).doesNotContain("Could not stop");
    }

    @Test
    void aStopAfterAMissedAlarmFindsNothingToStop() {
        engine.resume();
        WakeRuns runs = wakeRuns();
        wakes.put(ALARM, wake());
        runs.fire(ALARM, USER, NOW.minus(Duration.ofHours(1)));
        seconds(10);
        assertThat(alerts).containsExactly("Alarm missed");

        CompletableFuture<StopOutcome> outcome = runs.stop(USER, ALARM);
        seconds(10);

        assertThat(outcome).isCompletedWithValue(StopOutcome.NO_SESSION);
    }
}
