package org.gregochr.liminal.session;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class WakeRunsTest extends EngineFixture {

    private WakeRuns runs;

    @BeforeEach
    void makeRuns() {
        runs = wakeRuns();
        wakes.put(ALARM, wake(List.of("lounge"), List.of(), 10, 40, 20));
    }

    private WakeRuns runsReading(WakePlans plans) {
        return new WakeRuns(engine, ports, (userId, title, body) -> alerts.add(title), store, plans);
    }

    @Test
    void aFiringStartsTheWake() {
        runs.fire(ALARM, USER, NOW);
        seconds(5);

        assertThat(applied("play")).hasSize(1);
        assertThat(store.saved).containsOnlyKeys(WAKE_KEY);
    }

    @Test
    void oneFiringBegunTwiceIsOneWake() {
        runs.fire(ALARM, USER, NOW);
        runs.fire(ALARM, USER, NOW);
        seconds(5);
        runs.fire(ALARM, USER, NOW);
        wakeRuns().fire(ALARM, USER, NOW);
        seconds(5);

        assertThat(applied("play")).hasSize(1);
    }

    @Test
    void aFiringAlreadySavedIsNotStartedAgain() {
        runs.fire(ALARM, USER, NOW);
        seconds(5);
        engine.shutdown();
        seconds(1);
        engine = engine();

        wakeRuns().fire(ALARM, USER, NOW);
        seconds(5);

        assertThat(applied("play")).hasSize(1);
    }

    @Test
    void settingsThatCannotBeReadAreTriedAgain() {
        AtomicInteger tries = new AtomicInteger();
        runsReading((alarmId, firedAt) -> {
            if (tries.getAndIncrement() < 3) {
                throw new IllegalStateException("database down");
            }
            return Optional.of(wakes.get(alarmId));
        }).fire(ALARM, USER, NOW);
        seconds(50);

        assertThat(applied("play")).hasSize(1);
        assertThat(alerts).isEmpty();
    }

    @Test
    void settingsThatNeverComeArePushedAsMissingMusicIs() {
        runsReading((alarmId, firedAt) -> {
            throw new IllegalStateException("database down");
        }).fire(ALARM, USER, NOW);
        seconds(70);
        assertThat(alerts).containsExactly("Wake-up still trying");
        minutes(10);

        assertThat(alerts).containsExactly("Wake-up still trying", "Alarm failed");
        assertThat(sonos.sent).isEmpty();
        assertThat(sim.alive()).isEmpty();
    }

    @Test
    void anAlarmWithNothingSetUpIsPushed() {
        wakes.clear();

        runs.fire(ALARM, USER, NOW);
        seconds(5);

        assertThat(alerts).containsExactly("Alarm failed");
    }

    @Test
    void aStopWhileTheSettingsAreBeingReadStopsTheWake() {
        AtomicInteger tries = new AtomicInteger();
        WakeRuns slow = runsReading((alarmId, firedAt) -> {
            if (tries.getAndIncrement() < 3) {
                throw new IllegalStateException("database down");
            }
            return Optional.of(wakes.get(alarmId));
        });
        slow.fire(ALARM, USER, NOW);
        seconds(20);

        slow.stop(USER, ALARM);
        minutes(5);

        assertThat(sonos.sent).isEmpty();
        assertThat(alerts).isEmpty();
    }

    @Test
    void aFiringSleptThroughByTenMinutesIsMissedAndSaidOnce() {
        Instant due = NOW.minus(Duration.ofMinutes(10));

        java.util.concurrent.CompletableFuture<Fired> fired = runs.fire(ALARM, USER, due);
        seconds(5);
        wakeRuns().fire(ALARM, USER, due);
        seconds(5);

        assertThat(fired).isCompletedWithValue(Fired.GIVEN_UP);
        assertThat(alerts).containsExactly("Alarm missed");
        assertThat(sonos.sent).isEmpty();
        assertThat(store.saved.values()).singleElement()
            .satisfies(record -> assertThat(record.getEndedAt()).isNotNull());
    }

    @Test
    void aFiringSleptThroughByLessIsStartedWithThreeMinutesToDoIt() {
        sonos.fail("/favourites/radio_one", FakeApi.Fault.OFFLINE, 8);
        Instant due = NOW.minus(Duration.ofSeconds(590));
        wakes.put(ALARM, new WakePlan(USER, ALARM, due, List.of("lounge"), "radio_one", List.of(),
            new WakePlan.Levels(10, 40, 20)));

        runs.fire(ALARM, USER, due);
        minutes(3);

        assertThat(applied("play")).hasSize(1);
        assertThat(alerts).doesNotContain("Wake-up failed");
    }

    private final AtomicInteger reads = new AtomicInteger();

    private WakeRuns counting(int failures) {
        return runsReading((alarmId, firedAt) -> {
            if (reads.getAndIncrement() < failures) {
                throw new IllegalStateException("database down");
            }
            return Optional.of(wakes.get(alarmId));
        });
    }

    @Test
    void aFiringStillBeingReadIsNotBegunAgain() {
        WakeRuns slow = counting(100);
        slow.fire(ALARM, USER, NOW);
        seconds(1);

        slow.fire(ALARM, USER, NOW);
        seconds(1);

        assertThat(reads).hasValue(1);
        slow.stop(USER, ALARM);
    }

    @Test
    void aLaterFiringTakesTheEarliersPlaceWhileItIsBeingRead() {
        WakeRuns slow = counting(1);
        slow.fire(ALARM, USER, NOW);
        seconds(1);
        slow.fire(ALARM, USER, NOW.plusSeconds(1));
        seconds(60);

        assertThat(reads).hasValue(2);
        assertThat(store.saved).hasSize(1);
    }

    @Test
    void aFiringThatIsDoneWithIsForgotten() {
        wakes.clear();
        WakeRuns none = runsReading((alarmId, firedAt) -> {
            reads.incrementAndGet();
            return Optional.empty();
        });

        none.fire(ALARM, USER, NOW);
        seconds(1);
        none.fire(ALARM, USER, NOW);
        seconds(1);

        assertThat(reads).hasValue(2);
    }

    @Test
    void aWakeThatWasStartedIsNotReadAgain() {
        WakeRuns once = counting(0);
        once.fire(ALARM, USER, NOW);
        seconds(5);
        once.fire(ALARM, USER, NOW);
        seconds(5);

        assertThat(reads).hasValue(1);
    }

    @Test
    void stoppingAnAlarmThatNeverFiredSaysThereIsNoSession() {
        engine.resume();
        assertThat(runs.stop(USER, ALARM).join()).isEqualTo(StopOutcome.NO_SESSION);
    }

    @Test
    void stoppingARunningWakeSaysItIsStopping() {
        runs.fire(ALARM, USER, NOW);
        seconds(5);

        var outcome = runs.stop(USER, ALARM);
        seconds(20);

        assertThat(outcome.join()).isEqualTo(StopOutcome.STOPPING);
    }

    @Test
    void aMissedAlarmThatCannotBeLookedUpButIsSavedAlreadyIsNotPushedAgain() {
        Instant due = NOW.minus(Duration.ofMinutes(10));
        runs.fire(ALARM, USER, due);
        seconds(5);
        alerts.clear();
        store.failures = 1;

        wakeRuns().fire(ALARM, USER, due);
        seconds(5);

        assertThat(alerts).isEmpty();
    }

    @Test
    void aWakeStartedOnTimeKeepsItsTenMinutes() {
        runs.fire(ALARM, USER, NOW);
        seconds(5);

        assertThat(store.get(WAKE_KEY).getDeadline()).isEqualTo(NOW.plus(Duration.ofMinutes(10)));
    }
}
