package org.gregochr.liminal.service.alarm;

import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.model.AlarmType;
import org.gregochr.liminal.service.engine.FiringResult;
import org.gregochr.liminal.support.FakeEngine;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** A firing whose lock is busy, or that is stopped on its way, and the snooze it must leave alone. */
class AlarmFiringEdgeTest extends AlarmFiringFixture {

    private final AlarmLocks impatient = new AlarmLocks(Duration.ofMillis(100));

    /** Runs a firing on another thread while this one holds the alarm's lock from start to end. */
    private CompletableFuture<Void> ranWhileBusy(AlarmFiring.Due due) {
        AlarmTimes times = AlarmTimesTest.times("UTC");
        OneOffs oneOffs = new OneOffs(alarms, times, ledger, mock(PlatformTransactionManager.class),
            bound);
        AlarmFiring busy = new AlarmFiring(alarms, schedule, times, impatient, ledger, oneOffs, engine,
            notifications, Clock.fixed(NOW, ZoneOffset.UTC), bound, told::add);
        return CompletableFuture.runAsync(() -> busy.run(due), TestBounds.THREADS);
    }

    @Test
    void aSnoozeWhoseLockStaysBusyEndsWithoutOwingItsOneOff() throws Exception {
        stored(AlarmType.ONE_OFF, true);
        AlarmFiring.Due due = snoozeDue();
        impatient.lock(1).lock();
        try {
            ranWhileBusy(due).get(5, TimeUnit.SECONDS);
        } finally {
            impatient.lock(1).unlock();
        }

        assertThat(engine.firings).hasSize(1);
        assertThat(ledger.owed(1)).isEmpty();
        assertThat(ledger.inFlight(1)).isFalse();
    }

    @Test
    void aFiringThatGoesOnWithoutTheLockWaitsForTheEngineAndRaisesNoAlert() throws Exception {
        stored(AlarmType.RECURRING, true);
        engine.settleAtOnce = false;
        impatient.lock(1).lock();
        try {
            CompletableFuture<Void> job = ranWhileBusy(due(TODAY, false));
            FakeEngine.Firing fired = engine.firings.poll(5, TimeUnit.SECONDS);
            assertThat(fired).isNotNull();
            assertThat(job).isNotDone();

            fired.settled().complete(FiringResult.SAVED);
            job.get(5, TimeUnit.SECONDS);
        } finally {
            impatient.lock(1).unlock();
        }

        verifyNoInteractions(notifications);
    }

    @Test
    void aFiringStoppedBeforeItsJobRanAsksTheDatabaseNothingAboutIt() {
        stored(AlarmType.RECURRING, true);
        ledger.callOff(9, 1, NOW);

        firing.run(due(TODAY, false));

        assertThat(engine.firings).isEmpty();
        // The one read is the switching off of a one-off afterwards; nothing is read to decide whether to ring.
        verify(alarms, times(1)).findById(1L);
        verifyNoInteractions(notifications);
    }

    @Test
    void aStopPressedWhileTheAlarmWasReadIsNotAFailure() {
        Alarm alarm = stored(AlarmType.RECURRING, true);
        when(alarms.findById(1L)).thenAnswer(call -> {
            ledger.callOff(9, 1, NOW);
            return Optional.of(alarm);
        });

        firing.run(due(TODAY, false));

        assertThat(engine.calls).isEmpty();
        verifyNoInteractions(notifications);
    }

    @Test
    void aWakeNobodyStoppedIsOnlyFired() {
        stored(AlarmType.RECURRING, true);

        firing.run(due(TODAY, false));

        assertThat(engine.calls).containsExactly("fire 1");
    }

    @Test
    void aRingingSnoozeKeepsItsOwnJobSoThatARestartFiresItAgain() {
        stored(AlarmType.RECURRING, true);

        firing.run(snoozeDue());

        assertThat(schedule.snoozeStands(1, TODAY.toString())).isTrue();
    }

    @Test
    void cancellingOneSnoozeLeavesAnotherSetSince() {
        schedule.snooze(1, 4, NOW, TODAY);

        schedule.cancelSnooze(1, TODAY.toString());

        assertThat(schedule.snoozeStands(1, NOW.toString())).isTrue();
    }

    @Test
    void cancellingASnoozeThatHasGoneDoesNothing() {
        assertThatCode(() -> schedule.cancelSnooze(1, TODAY.toString())).doesNotThrowAnyException();
    }

    @Test
    void cancellingTheSnoozeOfThatMarkRemovesIt() {
        schedule.snooze(1, 4, NOW.plusSeconds(60), TODAY);

        schedule.cancelSnooze(1, NOW.plusSeconds(60).toString());

        assertThat(schedule.snoozedUntil(1)).isEmpty();
    }
}
