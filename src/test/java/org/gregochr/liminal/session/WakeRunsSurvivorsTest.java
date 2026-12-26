package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.Pause;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;

/** A firing's bounds and its races with Stop, where mutation testing found nothing to hold them. */
class WakeRunsSurvivorsTest extends EngineFixture {

    private static final List<String> ONE = List.of("lounge");

    private WakeRuns runs(SessionPorts over, WakePlans plans) {
        return new WakeRuns(engine, over, (userId, title, body) -> alerts.add(title), store, plans);
    }

    private static WakePlan plan() {
        return wake(ONE, List.of(), 10, 40, 20);
    }

    @Test
    void aReadBegunAtTheDeadlineIsStillGivenItsTime() {
        engine.resume();
        WakeRuns runs = runs(ports, (alarmId, firedAt) -> {
            if (sim.clock.instant().isBefore(NOW.plus(SessionEngine.DEADLINE))) {
                throw new IllegalStateException("database down");
            }
            sim.hold(Duration.ofSeconds(1));
            return Optional.of(plan());
        });

        runs.fire(ALARM, USER, NOW);
        minutes(12);

        assertThat(alerts).doesNotContain("Alarm failed");
        assertThat(applied("play")).isNotEmpty();
    }

    @Test
    void aReadThatHangsIsToldOfAsStillTryingAfterAMinute() {
        engine.resume();
        WakeRuns runs = runs(ports, (alarmId, firedAt) -> {
            sim.hold(Duration.ofMinutes(30));
            return Optional.of(plan());
        });

        runs.fire(ALARM, USER, NOW);
        seconds(90);

        assertThat(alerts).containsExactly("Wake-up still trying");
    }

    @Test
    void aStopOfAFiringBeingReadTellsWhatAnEarlierWakeOfTheAlarmCameTo() {
        engine.resume();
        startWake(plan());
        minutes(1);
        sonos.playing("radio_two", 20, "lounge");
        seconds(5);
        WakeRuns runs = runs(ports, (alarmId, firedAt) -> {
            sim.hold(Duration.ofMinutes(5));
            return Optional.of(plan());
        });
        runs.fire(ALARM, USER, sim.clock.instant());
        seconds(1);

        CompletableFuture<StopOutcome> outcome = runs.stop(USER, ALARM);
        seconds(30);

        assertThat(outcome).isCompletedWithValue(StopOutcome.OTHER_MUSIC);
    }

    @Test
    void anAlarmThatFiresAsTheAppShutsDownIsNeitherSavedNorToldOfAsMissed() {
        engine.shutdown();
        WakeRuns runs = runs(ports, (alarmId, firedAt) -> Optional.of(plan()));

        runs.fire(ALARM, USER, NOW.minus(Duration.ofHours(1)));
        seconds(30);

        assertThat(alerts).isEmpty();
        assertThat(store.saved).isEmpty();
    }

    private static boolean heldAtStart(Thread firing) {
        StackTraceElement[] stack = firing.getStackTrace();
        return firing.getState() == Thread.State.BLOCKED && stack.length > 0
            && "start".equals(stack[0].getMethodName());
    }

    /** A stop that lands between the settings being read and the wake being started, held there by the lock. */
    @Test
    void aStopThatGetsInBeforeTheWakeIsStartedIsNotOverruled() throws InterruptedException {
        engine.resume();
        Map<String, Thread> threads = new ConcurrentHashMap<>();
        SessionPorts real = new SessionPorts(ports.sonos(), ports.hue(), ports.followed(), ports.clock(),
            ports.nanos(), Pause.realTime(), (name, work) -> threads.put(name, Thread.ofPlatform().start(work)));
        WakeRuns runs = runs(real, (alarmId, firedAt) -> Optional.of(plan()));
        synchronized (runs) {
            runs.fire(ALARM, USER, NOW);
            Thread firing = threads.get("fire " + ALARM);
            while (!heldAtStart(firing)) {
                assertThat(firing.isAlive()).isTrue();
                Thread.onSpinWait();
            }
            runs.stop(USER, ALARM);
        }
        threads.get("fire " + ALARM).join();
        minutes(1);

        assertThat(applied("play")).isEmpty();
        assertThat(engine.sessions(USER)).isEmpty();
    }
}
