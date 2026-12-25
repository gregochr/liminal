package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.StopSignal;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/** A database that hangs, rather than fails: a call to it is held on a latch until the test lets it go. */
class HungStoreTest extends EngineFixture {

    private final StopSignal latch = new StopSignal();

    /** How many calls have been made of the database, held ones included. */
    private final AtomicInteger calls = new AtomicInteger();

    private void hold() {
        sim.await(latch, Duration.ofDays(1));
    }

    /** Every call of the store from here on that is among the first this many is held. */
    private void hang(int first) {
        store.before = () -> {
            if (calls.getAndIncrement() < first) {
                hold();
            }
        };
    }

    private WakeRuns runsReading(WakePlans plans) {
        return new WakeRuns(engine, ports, (userId, title, body) -> alerts.add(title), store, plans);
    }

    private WakeRuns hungSettings() {
        wakes.put(ALARM, wake(List.of("lounge"), List.of(), 10, 40, 20));
        return runsReading((alarmId, firedAt) -> {
            calls.incrementAndGet();
            hold();
            return Optional.of(wakes.get(alarmId));
        });
    }

    private void release() {
        latch.stop();
        minutes(1);
    }

    @Test
    void aWakeWhoseSavedLookUpHangsStillRings() {
        wakes.put(ALARM, wake(List.of("lounge"), List.of(), 10, 40, 20));
        hang(1);

        wakeRuns().fire(ALARM, USER, NOW);
        seconds(20);

        assertThat(applied("play")).hasSize(1);
    }

    @Test
    void settingsThatHangAndThenAnswerAreReadOnceAndTheAlarmRings() {
        hungSettings().fire(ALARM, USER, NOW);
        seconds(120);
        assertThat(applied("play")).isEmpty();
        assertThat(alerts).containsExactly("Wake-up still trying");

        release();

        assertThat(applied("play")).hasSize(1);
        assertThat(calls).hasValue(1);
    }

    @Test
    void settingsThatHangPastTheDeadlineAreToldOnceAndALateAnswerDoesNothing() {
        // Its deadline falls between two of the waits for the read, which end no later than it.
        hungSettings().fire(ALARM, USER, NOW.minusSeconds(3));

        seconds(596);
        assertThat(alerts).containsExactly("Wake-up still trying");
        seconds(2);
        assertThat(alerts).containsExactly("Wake-up still trying", "Alarm failed");
        release();

        assertThat(alerts).hasSize(2);
        assertThat(sonos.sent).isEmpty();
        assertThat(calls).hasValue(1);
        assertThat(sim.alive()).isEmpty();
    }

    @Test
    void aStopDuringAHungReadLeavesNothingToRingOrToTell() {
        WakeRuns runs = hungSettings();
        runs.fire(ALARM, USER, NOW);
        // Just before the wait after which it would be told that the alarm cannot be read.
        seconds(58);

        runs.stop(USER, ALARM);
        minutes(11);
        release();

        assertThat(sonos.sent).isEmpty();
        assertThat(alerts).isEmpty();
    }

    @Test
    void aMissedAlarmThatCannotBeSavedForAHangIsStillTold() {
        hang(2);

        wakeRuns().fire(ALARM, USER, NOW.minus(Duration.ofMinutes(10)));
        seconds(20);

        assertThat(alerts).containsExactly("Alarm missed");
        release();
        assertThat(alerts).hasSize(1);
    }

    @Test
    void aSleepWhoseSaveHangsIsGivenUpAtItsDeadlineAndALateSaveStartsNothing() {
        hang(1);
        startSleep(sleep(List.of("lounge"), List.of()));

        seconds(599);
        assertThat(alerts).containsExactly("Sleep timer still trying");
        seconds(2);
        assertThat(alerts).containsExactly("Sleep timer still trying", "Sleep timer failed");
        release();

        assertThat(sonos.sent).isEmpty();
        assertThat(store.saved.values()).singleElement()
            .satisfies(record -> assertThat(record.getEndedAt()).isNotNull());
    }

    @Test
    void takingUpDoesNotWaitOnAHungReadAndTakesUpItsAnswerWhenItComes() {
        startSleep(sleep(List.of("lounge"), List.of()));
        seconds(5);
        engine.shutdown();
        seconds(1);
        engine = engine();
        hang(1);
        Instant before = sim.clock.instant();

        engine.resume();

        assertThat(Duration.between(before, sim.clock.instant())).isEqualTo(StoreRead.BOUND);
        seconds(60);
        assertThat(engine.sessions(USER)).isEmpty();
        // However long it hangs, one read is out.
        assertThat(calls).hasValue(1);
        release();
        assertThat(engine.sessions(USER)).hasSize(1);
    }

    @Test
    void takingUpDoesNotWaitOnAHungClearOut() {
        store.before = () -> {
            if (calls.getAndIncrement() == 1) {
                hold();
            }
        };
        Instant before = sim.clock.instant();

        engine.resume();

        assertThat(Duration.between(before, sim.clock.instant())).isEqualTo(StoreRead.BOUND);
        release();
    }
}
