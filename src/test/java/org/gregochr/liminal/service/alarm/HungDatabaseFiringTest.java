package org.gregochr.liminal.service.alarm;

import org.gregochr.liminal.model.AlarmType;
import org.gregochr.liminal.service.engine.FiringResult;
import org.gregochr.liminal.support.FakeEngine;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A firing while the database or the schedule hangs. */
class HungDatabaseFiringTest extends HungDatabaseFixture {

    @Test
    void anAlarmWhoseReadHangsRingsForTheUserKeptInItsJob() throws Exception {
        when(alarms.findById(1L)).thenAnswer(call -> never(Optional.empty()));

        finishes(() -> firing.run(due(false)));

        assertRangForItsOwner();
        assertThat(ledger.inFlight(1)).isFalse();
    }

    @Test
    void anAlarmWhoseLockIsHeldByAHungCallRingsAllTheSameAndItsOneOffIsStillOwed() throws Exception {
        when(alarms.findById(1L)).thenReturn(Optional.of(alarm(AlarmType.ONE_OFF)));
        locks.lock(1).lock();
        try {
            finishes(() -> firing.run(due(false)));
        } finally {
            locks.lock(1).unlock();
        }

        assertRangForItsOwner();
        assertThat(ledger.owed(1)).contains(DUE);
        assertThat(ledger.inFlight(1)).isFalse();
    }

    @Test
    void aSnoozeThatCannotBeLookedUpInTimeRings() throws Exception {
        when(schedule.snoozeStands(1, "mark")).thenAnswer(call -> never(false));
        when(alarms.findById(1L)).thenReturn(Optional.of(alarm(AlarmType.RECURRING)));

        finishes(() -> firing.run(due(true)));

        assertRangForItsOwner();
    }

    @Test
    void theEngineIsHandedAFiringBeforeTheWaitingSnoozeIsLookedFor() throws Exception {
        when(alarms.findById(1L)).thenReturn(Optional.of(alarm(AlarmType.RECURRING)));
        when(schedule.snoozeMark(1)).thenAnswer(call -> never(Optional.empty()));
        AlarmFiring patient = firing(TestBounds.generous(), engine);

        CompletableFuture<Void> job = started(() -> patient.run(due(false)));
        assertThat(reached.await(5, TimeUnit.SECONDS)).isTrue();

        assertRangForItsOwner();
        hung.countDown();
        job.get(5, TimeUnit.SECONDS);
    }

    @Test
    void onlyTheSnoozeThatWasWaitingIsCancelled() {
        when(alarms.findById(1L)).thenReturn(Optional.of(alarm(AlarmType.RECURRING)));
        when(schedule.snoozeMark(1)).thenReturn(Optional.of("waiting"));

        firing.run(due(false));

        verify(schedule).cancelSnooze(1, "waiting");
    }

    @Test
    void aOneOffWhoseSwitchingOffHangsIsOwed() throws Exception {
        when(alarms.findById(1L)).thenReturn(Optional.of(alarm(AlarmType.ONE_OFF)));
        when(alarms.disableIfOfType(1L, AlarmType.ONE_OFF, DISABLED_ON, DISABLED_AT))
            .thenAnswer(call -> never(0));

        finishes(() -> firing.run(due(false)));

        assertThat(ledger.owed(1)).contains(DUE);
        assertThat(ledger.inFlight(1)).isFalse();
    }

    @Test
    void aStopThatLandsAsTheFiringIsHandedOverStopsTheEngineAgain() {
        when(alarms.findById(1L)).thenReturn(Optional.of(alarm(AlarmType.RECURRING)));
        FakeEngine stopped = new FakeEngine() {
            @Override
            public CompletableFuture<FiringResult> fire(long alarmId, long userId, Instant at) {
                ledger.stopped(userId, alarmId, NOW);
                return super.fire(alarmId, userId, at);
            }
        };

        firing(bound, stopped).run(due(false));

        assertThat(stopped.calls).containsExactly("fire 1", "stopWake 1");
    }
}
