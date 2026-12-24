package org.gregochr.liminal.homecontrol;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

/** A stop wins over whatever settling has learned. */
class SettlerStopTest extends SettlerFixture {

    @Test
    void aStopDuringAWaitEndsItWithNoMoreReads() {
        reads.lookups.add(found("running"));
        Settler stopping = new Settler(reads, clock, (signal, delay) -> signal.stop());

        Settlement settled = stopping.settle(unknown(ID), ROOM, null, MutableClock.START.plusSeconds(600), stop);

        assertThat(settled).isEqualTo(new Settlement.Stopped());
        assertThat(reads.commandReads).hasSize(1);
        assertThat(reads.stateReads).isEmpty();
    }

    @Test
    void aStopDuringAWaitForARampMeansItsStateIsNotReadAgain() {
        reads.states.add(Optional.of(IDLE));
        Settler stopping = new Settler(reads, clock, (signal, delay) -> signal.stop());

        Settlement settled = stopping.settle(unknown(ID), ROOM, EXPECTED, MutableClock.START.plusSeconds(600), stop);

        assertThat(settled).isEqualTo(new Settlement.Stopped());
        assertThat(reads.stateReads).hasSize(1);
    }

    @Test
    void aStopIsSeenByAWaiterAndByWhoeverAsks() throws InterruptedException {
        StopSignal signal = new StopSignal();
        assertThat(signal.await(Duration.ZERO)).isFalse();
        assertThat(signal.stopped()).isFalse();

        signal.stop();

        assertThat(signal.await(Duration.ofSeconds(FakeService.PATIENCE_SECONDS))).isTrue();
        assertThat(signal.stopped()).isTrue();
    }

    @Test
    void aStopWinsOverARampThatTheSameReadShowsInstalled() {
        reads.states.add(Optional.of(INSTALLED));
        reads.onState = stop::stop;

        assertThat(settle(ID, EXPECTED)).isEqualTo(new Settlement.Stopped());
        assertThat(reads.commandReads).isEmpty();
    }

    @Test
    void aStopDuringAStateReadStopsBeforeTheCommandIsAskedFor() {
        reads.states.add(Optional.of(IDLE));
        reads.onState = stop::stop;

        assertThat(settle(ID, EXPECTED)).isEqualTo(new Settlement.Stopped());
        assertThat(reads.commandReads).isEmpty();
    }

    @Test
    void aStopDuringACommandReadStopsBeforeTheStateIsRead() {
        reads.lookups.add(found("succeeded"));
        reads.onCommand = stop::stop;

        assertThat(settle(ID, null)).isEqualTo(new Settlement.Stopped());
        assertThat(reads.stateReads).isEmpty();
    }

    @Test
    void aStopDuringTheFinalStateReadWins() {
        reads.lookups.add(found("succeeded"));
        reads.states.add(Optional.of(IDLE));
        reads.onState = stop::stop;

        assertThat(settle(ID, null)).isEqualTo(new Settlement.Stopped());
    }

    @Test
    void aStopBeforeItStartsMeansNothingIsLearned() {
        stop.stop();
        reads.lookups.add(found("succeeded"));
        reads.states.add(Optional.of(IDLE));

        assertThat(settle(ID, null)).isEqualTo(new Settlement.Stopped());
    }

    @Test
    void anInterruptedWaitStopsAndKeepsTheInterrupt() {
        reads.lookups.add(found("running"));
        Settler interrupted = new Settler(reads, clock, (signal, delay) -> {
            throw new InterruptedException();
        });

        Settlement settled = interrupted.settle(unknown(ID), ROOM, null, MutableClock.START.plusSeconds(600), stop);

        assertThat(settled).isEqualTo(new Settlement.Stopped());
        assertThat(Thread.interrupted()).isTrue();
    }

    @Test
    void anInterruptSeenByAReadStopsIt() {
        reads.lookups.add(found("succeeded"));
        reads.onCommand = () -> Thread.currentThread().interrupt();

        assertThat(settle(ID, null)).isEqualTo(new Settlement.Stopped());
        assertThat(Thread.interrupted()).isTrue();
    }

    @Test
    void aStopEndsARealWaitThatWouldOtherwiseLastAnHour() throws InterruptedException {
        AtomicReference<Throwable> failed = new AtomicReference<>();
        Thread waiting = Thread.ofPlatform().daemon().start(() -> {
            try {
                Pause.realTime().await(stop, Duration.ofHours(1));
            } catch (InterruptedException e) {
                failed.set(e);
            }
        });
        Instant giveUp = Instant.now().plusSeconds(FakeService.PATIENCE_SECONDS);
        while (waiting.getState() != Thread.State.TIMED_WAITING) {
            assertThat(Instant.now()).isBefore(giveUp);
            Thread.onSpinWait();
        }

        stop.stop();

        assertThat(waiting.join(Duration.ofSeconds(FakeService.PATIENCE_SECONDS))).isTrue();
        assertThat(failed.get()).isNull();
    }
}
