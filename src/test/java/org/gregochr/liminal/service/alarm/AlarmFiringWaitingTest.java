package org.gregochr.liminal.service.alarm;

import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.model.AlarmType;
import org.gregochr.liminal.service.engine.FiringResult;
import org.gregochr.liminal.support.FakeEngine;
import org.junit.jupiter.api.Test;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/** What is decided while a firing waits for the lock or for the engine. */
class AlarmFiringWaitingTest extends AlarmFiringFixture {

    @Test
    void aSnoozeCancelledOrReplacedWhileItsFiringWaitedDoesNotRing()
            throws InterruptedException, ExecutionException, TimeoutException {
        stored(AlarmType.RECURRING, true);
        for (Runnable calledOff : List.<Runnable>of(() -> schedule.cancelSnooze(1),
                () -> schedule.snooze(1, 4, NOW.plusSeconds(540), NOW))) {
            AlarmFiring.Due due = snoozeDue();
            locks.lock(1).lock();
            CompletableFuture<Void> job;
            try {
                job = queued(due);
                calledOff.run();
            } finally {
                locks.lock(1).unlock();
            }
            job.get(5, TimeUnit.SECONDS);
        }

        assertThat(engine.firings).isEmpty();
    }

    @Test
    void anAlarmStoppedWhileItsFiringWaitedDoesNotRingAndItsOneOffGoesOff()
            throws InterruptedException, ExecutionException, TimeoutException {
        stored(AlarmType.ONE_OFF, true);
        locks.lock(1).lock();
        CompletableFuture<Void> job;
        try {
            job = queued(due(TODAY, false));
            ledger.callOff(9, 1, NOW);
        } finally {
            locks.lock(1).unlock();
        }
        job.get(5, TimeUnit.SECONDS);

        assertThat(engine.firings).isEmpty();
        verify(alarms).disableIfOfType(1L, AlarmType.ONE_OFF, DISABLED_ON, DISABLED_AT);
    }

    @Test
    void anAlarmMovedAsItFellDueDoesNotRingAtItsOldTime()
            throws InterruptedException, ExecutionException, TimeoutException {
        for (AlarmType type : AlarmType.values()) {
            Alarm alarm = stored(type, true);
            AlarmFiring.Due due = scheduled(alarm);
            locks.lock(1).lock();
            CompletableFuture<Void> job;
            try {
                job = queued(due);
                alarm.setWakeTime(LocalTime.of(9, 0));
                alarm.setDate(LocalDate.of(2026, 3, 3));
            } finally {
                locks.lock(1).unlock();
            }
            job.get(5, TimeUnit.SECONDS);
        }

        assertThat(engine.firings).isEmpty();
    }

    @Test
    void doesNotReturnUntilTheFiringIsSettledAndHoldsNoLockWhileWaiting()
            throws InterruptedException, ExecutionException, TimeoutException {
        stored(AlarmType.ONE_OFF, true);
        engine.settleAtOnce = false;
        CompletableFuture<Void> job = CompletableFuture.runAsync(() -> firing.run(due(TODAY, false)),
            task -> Thread.ofPlatform().daemon().start(task));

        FakeEngine.Firing fired = engine.firings.poll(5, TimeUnit.SECONDS);
        CompletableFuture<Void> other = CompletableFuture.runAsync(() -> locks.run(1, () -> { }),
            task -> Thread.ofPlatform().daemon().start(task));
        other.get(5, TimeUnit.SECONDS);
        assertThat(job).isNotDone();
        assertThat(ledger.inFlight(1)).isTrue();
        verify(alarms, never()).disableIfOfType(1L, AlarmType.ONE_OFF, DISABLED_ON, DISABLED_AT);

        fired.settled().complete(FiringResult.SAVED);
        job.get(5, TimeUnit.SECONDS);
        verify(alarms).disableIfOfType(1L, AlarmType.ONE_OFF, DISABLED_ON, DISABLED_AT);
    }
}
