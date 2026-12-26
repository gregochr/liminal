package org.gregochr.liminal.service.alarm;

import org.gregochr.liminal.model.AlarmType;
import org.gregochr.liminal.repository.UserRepository;
import org.gregochr.liminal.service.ConflictException;
import org.gregochr.liminal.service.engine.SessionPhase;
import org.gregochr.liminal.session.StopOutcome;
import org.gregochr.liminal.support.FakeEngine;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.QueryTimeoutException;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.gregochr.liminal.service.alarm.TestBounds.finishes;
import static org.gregochr.liminal.service.alarm.TestBounds.started;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** A stop or a snooze while the database hangs. */
class HungDatabaseStopTest extends HungDatabaseFixture {

    private final List<Long> told = new ArrayList<>();
    private AlarmService service;

    @BeforeEach
    void makeService() {
        service = service(bound);
    }

    private AlarmService service(StoreBound store) {
        return new AlarmService(alarms, mock(UserRepository.class), schedule, mock(AlarmRules.class), locks,
            engine, ledger, told::add, clock, manager, store);
    }

    /**
     * For a Stop that meets a lock somebody else holds: the store is waited for long, so that it is the wait for the
     * lock that runs out. With both equally short, the abandoned store call could still be given the lock later and
     * stop the engine a second time.
     */
    private void waitForTheLockRatherThanTheStore() {
        service = service(TestBounds.generous());
    }

    @Test
    void aStopWhileTheDatabaseHangsAnswersWithWhatTheEngineSaid() throws Exception {
        engine.sessions.put(4L, List.of(FakeEngine.wake(1, SessionPhase.values()[0])));
        when(alarms.markStopped(1L, 4L, NOW)).thenAnswer(call -> held(1));
        List<StopOutcome> answered = new ArrayList<>();

        finishes(() -> answered.add(service.stop(4, 1).join()));

        assertThat(answered).containsExactly(StopOutcome.QUIET);
        assertThat(engine.calls).containsExactly("stopWake 1");
        verifyNoInteractions(notifications);
        assertThat(told).containsExactly(4L);
    }

    @Test
    void aStopIsNotStuckBehindALockThatAHungCallHolds() throws Exception {
        waitForTheLockRatherThanTheStore();
        engine.sessions.put(4L, List.of(FakeEngine.wake(1, SessionPhase.values()[0])));
        List<StopOutcome> answered = new ArrayList<>();
        locks.lock(1).lock();
        try {
            finishes(() -> answered.add(service.stop(4, 1).join()));
        } finally {
            locks.lock(1).unlock();
        }

        assertThat(answered).containsExactly(StopOutcome.QUIET);
    }

    @Test
    void anAlarmStoppedWhileItsReadHangsAndBeforeTheEngineHadItDoesNotRing() throws Exception {
        waitForTheLockRatherThanTheStore();
        when(alarms.findById(1L)).thenAnswer(call -> held(Optional.of(alarm(AlarmType.RECURRING))));
        AlarmFiring patient = firing(TestBounds.generous(), engine);
        CompletableFuture<Void> job = started(() -> patient.run(due(false)));
        assertThat(reached.await(5, TimeUnit.SECONDS)).isTrue();

        finishes(() -> service.stop(4, 1).join());
        hung.countDown();
        job.get(5, TimeUnit.SECONDS);

        assertThat(engine.firings).isEmpty();
        assertThat(engine.calls).containsExactly("stopWake 1");
        verifyNoInteractions(notifications);
    }

    @Test
    void aSnoozeIsRefusedInTimeWhenTheDatabaseHangs() throws Exception {
        refusedInTime(() -> service.snooze(4, 1));
    }

    @Test
    void cancellingASnoozeIsRefusedInTimeWhenTheDatabaseHangs() throws Exception {
        refusedInTime(() -> service.cancelSnooze(4, 1));
    }

    @Test
    void aSnoozeStoredAfterItsAlarmWasStoppedIsTakenAwayAgain() {
        when(alarms.findByIdAndUserId(1L, 4L)).thenReturn(Optional.of(alarm(AlarmType.RECURRING)));
        engine.sessions.put(4L, List.of(FakeEngine.wake(1, SessionPhase.RUNNING)));
        org.mockito.Mockito.doAnswer(call -> {
            ledger.callOff(4, 1, NOW);
            return null;
        }).when(schedule).snooze(1, 4, NOW.plus(AlarmService.SNOOZE), NOW);

        assertThatThrownBy(() -> service.snooze(4, 1)).isInstanceOf(ConflictException.class);

        verify(schedule).cancelSnooze(1, NOW.plus(AlarmService.SNOOZE).toString());
        assertThat(engine.calls).isEmpty();
    }

    private void refusedInTime(Runnable asked) throws Exception {
        when(alarms.findByIdAndUserId(1L, 4L)).thenAnswer(call -> held(Optional.empty()));

        finishes(() -> assertThatThrownBy(asked::run).isInstanceOf(QueryTimeoutException.class));
    }
}
