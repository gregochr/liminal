package org.gregochr.liminal.service.alarm;

import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.repository.AlarmRepository;
import org.gregochr.liminal.repository.UserRepository;
import org.gregochr.liminal.service.engine.SessionPhase;
import org.gregochr.liminal.session.StopOutcome;
import org.gregochr.liminal.support.FakeEngine;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Stop must work for a ringing alarm when the database does not. */
class StopWithoutDatabaseTest {

    private final AlarmRepository alarms = mock(AlarmRepository.class);
    private final AlarmSchedule schedule = mock(AlarmSchedule.class);
    private final FakeEngine engine = new FakeEngine();
    private final AlarmLocks locks = new AlarmLocks();
    private final FiringLedger ledger = new FiringLedger();
    private final List<Long> told = new java.util.concurrent.CopyOnWriteArrayList<>();
    private final AlarmService service = new AlarmService(alarms, mock(UserRepository.class), schedule,
        mock(AlarmRules.class), locks, engine, ledger, told::add, Clock.systemUTC(),
        mock(PlatformTransactionManager.class), TestBounds.generous());

    private void databaseDown() {
        when(alarms.findByIdAndUserId(7L, 1L)).thenThrow(new DataAccessResourceFailureException("down"));
    }

    @Test
    void aWakeTheEngineHoldsForThisUserIsStopped() {
        databaseDown();
        engine.sessions.put(1L, List.of(FakeEngine.wake(7, SessionPhase.ENDED)));

        assertThat(service.stop(1, 7).join()).isEqualTo(StopOutcome.QUIET);

        assertThat(engine.calls).containsExactly("stopWake 7");
    }

    @Test
    void theEngineIsToldBeforeADatabaseThatIsHanging()
            throws InterruptedException, ExecutionException, TimeoutException {
        CountDownLatch asked = new CountDownLatch(1);
        CountDownLatch answer = new CountDownLatch(1);
        when(alarms.findByIdAndUserId(7L, 1L)).thenAnswer(call -> {
            asked.countDown();
            assertThat(answer.await(5, TimeUnit.SECONDS)).isTrue();
            return Optional.of(Alarm.builder().id(7L).build());
        });
        engine.sessions.put(1L, List.of(FakeEngine.wake(7, SessionPhase.RUNNING)));
        CompletableFuture<StopOutcome> stopping = CompletableFuture.supplyAsync(() -> service.stop(1, 7).join(),
            task -> Thread.ofPlatform().daemon().start(task));

        assertThat(asked.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(engine.calls).containsExactly("stopWake 7");
        assertThat(stopping).isNotDone();
        answer.countDown();

        assertThat(stopping.get(5, TimeUnit.SECONDS)).isEqualTo(StopOutcome.QUIET);
    }

    @Test
    void theEngineIsToldBeforeTheAlarmsLockIsFree()
            throws InterruptedException, ExecutionException, TimeoutException {
        when(alarms.findByIdAndUserId(7L, 1L)).thenReturn(Optional.of(Alarm.builder().id(7L).build()));
        engine.sessions.put(1L, List.of(FakeEngine.wake(7, SessionPhase.RUNNING)));
        CompletableFuture<Void> stopping;
        locks.lock(7).lock();
        try {
            stopping = CompletableFuture.runAsync(() -> service.stop(1, 7),
                task -> Thread.ofPlatform().daemon().start(task));
            long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (!locks.lock(7).hasQueuedThreads()) {
                assertThat(System.nanoTime()).isLessThan(until);
                Thread.onSpinWait();
            }
            assertThat(engine.calls).containsExactly("stopWake 7");
        } finally {
            locks.lock(7).unlock();
        }
        stopping.get(5, TimeUnit.SECONDS);
        assertThat(engine.calls).containsExactly("stopWake 7", "stopWake 7");
    }

    @Test
    void whileStillStartingUpTheEngineKeepsTheStopThoughTheDatabaseIsDown() {
        databaseDown();
        engine.loaded = false;

        assertThat(service.stop(1, 7).join()).isEqualTo(StopOutcome.QUIET);
    }

    @Test
    void anAlarmNobodyCanShowToBeTheirsGetsNoAnswerAndIsAskedOfTheEngineOnlyAsTheirs() {
        databaseDown();
        engine.sessions.put(1L, List.of(FakeEngine.wake(8, SessionPhase.RUNNING), FakeEngine.sleep(
            SessionPhase.RUNNING)));

        assertThatThrownBy(() -> service.stop(1, 7)).isInstanceOf(DataAccessResourceFailureException.class);

        // The press is kept all the same, and counts against this user's own alarm only.
        assertThat(ledger.calledOff(1, 7, false, Instant.EPOCH)).isTrue();
        assertThat(ledger.calledOff(2, 7, false, Instant.EPOCH)).isFalse();
    }

    /** Every change that stops a ringing wake: switching it off both ways, and deleting it. */
    private List<Runnable> changesThatStop() {
        Alarm off = Alarm.builder().id(7L).enabled(false).build();
        return List.of(() -> service.update(1, 7, off), () -> service.setEnabled(1, 7, false),
            () -> service.delete(1, 7));
    }

    @Test
    void switchingOffOrDeletingARingingAlarmStopsItThoughItCannotBeRead() {
        databaseDown();
        engine.sessions.put(1L, List.of(FakeEngine.wake(7, SessionPhase.RUNNING)));

        for (Runnable change : changesThatStop()) {
            assertThatThrownBy(change::run).isInstanceOf(DataAccessResourceFailureException.class);
        }

        // Before the lock, and again under it.
        assertThat(engine.calls).hasSize(6).containsOnly("stopWake 7");
        assertThat(told).hasSize(6).containsOnly(1L);
    }

    @Test
    void aChangeThatCannotBeReadStopsNoWakeNotShownToBeTheirsAndNoneItWouldNotHaveStopped() {
        databaseDown();
        engine.sessions.put(2L, List.of(FakeEngine.wake(7, SessionPhase.RUNNING)));
        for (Runnable change : changesThatStop()) {
            assertThatThrownBy(change::run).isInstanceOf(DataAccessResourceFailureException.class);
        }
        engine.sessions.put(1L, List.of(FakeEngine.wake(7, SessionPhase.RUNNING)));
        assertThatThrownBy(() -> service.setEnabled(1, 7, true))
            .isInstanceOf(DataAccessResourceFailureException.class);
        assertThatThrownBy(() -> service.update(1, 7, Alarm.builder().id(7L).enabled(true).build()))
            .isInstanceOf(DataAccessResourceFailureException.class);

        assertThat(engine.calls).isEmpty();
    }

    @Test
    void aStopWithTheDatabaseDownStillKeepsAFiringOnItsWayFromRinging() {
        databaseDown();
        engine.sessions.put(1L, List.of(FakeEngine.wake(7, SessionPhase.RUNNING)));
        Instant fellDue = Instant.now().minusSeconds(60);

        service.stop(1, 7).join();

        assertThat(ledger.calledOff(1, 7, false, fellDue)).isTrue();
    }
}
