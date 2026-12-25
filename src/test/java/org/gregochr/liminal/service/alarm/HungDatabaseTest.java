package org.gregochr.liminal.service.alarm;

import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.model.AlarmType;
import org.gregochr.liminal.model.User;
import org.gregochr.liminal.repository.AlarmRepository;
import org.gregochr.liminal.repository.UserRepository;
import org.gregochr.liminal.service.ConflictException;
import org.gregochr.liminal.service.engine.FiringResult;
import org.gregochr.liminal.service.engine.SessionPhase;
import org.gregochr.liminal.service.push.NotificationService;
import org.gregochr.liminal.session.StopOutcome;
import org.gregochr.liminal.support.FakeEngine;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.quartz.SchedulerException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * A database or schedule that hangs, rather than fails, on the paths that ring, stop and snooze an alarm. The call is
 * held at a latch that is opened only when the test ends, and what waits for it is given a time far beyond its bound.
 */
class HungDatabaseTest {

    private static final Instant NOW = Instant.parse("2026-03-02T12:00:00Z");
    private static final Instant DUE = Instant.parse("2026-03-02T07:00:00Z");
    private static final Duration SHORT = Duration.ofMillis(100);
    private static final LocalDate DISABLED_ON = LocalDate.of(2026, 3, 2);
    private static final LocalTime DISABLED_AT = LocalTime.of(7, 0);

    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final AlarmRepository alarms = mock(AlarmRepository.class);
    private final AlarmSchedule schedule = mock(AlarmSchedule.class);
    private final PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
    private final FakeEngine engine = new FakeEngine();
    private final FiringLedger ledger = new FiringLedger();
    private final AlarmLocks locks = new AlarmLocks(SHORT);
    private final StoreBound bound = new StoreBound(TestBounds.THREADS, SHORT);
    private final CountDownLatch hung = new CountDownLatch(1);
    private final CountDownLatch reached = new CountDownLatch(1);
    private final List<Long> told = new ArrayList<>();
    private final NotificationService notifications = mock(NotificationService.class);
    private AlarmFiring firing;
    private AlarmService service;

    @BeforeEach
    void setUp() {
        firing = firing(bound, engine);
        service = new AlarmService(alarms, mock(UserRepository.class), schedule, mock(AlarmRules.class), locks,
            engine, ledger, told::add, clock, manager, bound);
    }

    @AfterEach
    void letGo() {
        hung.countDown();
    }

    private AlarmFiring firing(StoreBound store, FakeEngine to) {
        AlarmTimes times = AlarmTimesTest.times("UTC");
        OneOffs oneOffs = new OneOffs(alarms, times, ledger, manager, store);
        return new AlarmFiring(alarms, schedule, times, locks, ledger, oneOffs, to, notifications, clock, store,
            userId -> { });
    }

    private static Alarm alarm(AlarmType type) {
        return Alarm.builder().id(1L).user(User.builder().id(4L).build()).alarmType(type)
            .days(List.of(DayOfWeek.values())).date(DISABLED_ON).wakeTime(DISABLED_AT).enabled(true).build();
    }

    private <T> T held(T then) {
        reached.countDown();
        try {
            hung.await();
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
        return then;
    }

    private static AlarmFiring.Due due(boolean snooze) {
        return new AlarmFiring.Due(1, 4, DUE, snooze, snooze ? "mark" : null);
    }

    private static CompletableFuture<Void> started(Runnable work) {
        return CompletableFuture.runAsync(work, TestBounds.THREADS);
    }

    private static void finishes(Runnable work) throws Exception {
        started(work).get(5, TimeUnit.SECONDS);
    }

    private void rangForItsOwner() {
        assertThat(engine.firings).singleElement().satisfies(fired -> assertThat(fired.userId()).isEqualTo(4));
    }

    @Test
    void anAlarmWhoseReadHangsRingsForTheUserKeptInItsJob() throws Exception {
        when(alarms.findById(1L)).thenAnswer(call -> held(Optional.empty()));

        finishes(() -> firing.run(due(false)));

        rangForItsOwner();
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

        rangForItsOwner();
        assertThat(ledger.owed(1)).contains(DUE);
        assertThat(ledger.inFlight(1)).isFalse();
        verifyNoInteractions(notifications);
    }

    @Test
    void aSnoozeThatCannotBeLookedUpInTimeRings() throws Exception {
        when(schedule.snoozeStands(1, "mark")).thenAnswer(call -> held(false));
        when(alarms.findById(1L)).thenReturn(Optional.of(alarm(AlarmType.RECURRING)));

        finishes(() -> firing.run(due(true)));

        rangForItsOwner();
        // It is the snooze ringing: there is none waiting for it to replace.
        verify(schedule, never()).cancelSnoozeSetBy(1, 4, NOW);
    }

    @Test
    void aSnoozeWhoseLookupFailsRings() throws Exception {
        when(schedule.snoozeStands(1, "mark")).thenThrow(new ScheduleException(new SchedulerException("down")));
        when(alarms.findById(1L)).thenReturn(Optional.of(alarm(AlarmType.RECURRING)));

        finishes(() -> firing.run(due(true)));

        rangForItsOwner();
    }

    @Test
    void theEngineIsHandedAFiringBeforeTheWaitingSnoozeIsLookedFor() throws Exception {
        when(alarms.findById(1L)).thenReturn(Optional.of(alarm(AlarmType.RECURRING)));
        when(schedule.cancelSnoozeSetBy(1, 4, NOW)).thenAnswer(call -> held(false));
        AlarmFiring patient = firing(TestBounds.generous(), engine);

        CompletableFuture<Void> job = started(() -> patient.run(due(false)));
        assertThat(reached.await(5, TimeUnit.SECONDS)).isTrue();

        rangForItsOwner();
        hung.countDown();
        job.get(5, TimeUnit.SECONDS);
    }

    @Test
    void onlyTheSnoozeThatWasWaitingIsCancelled() {
        when(alarms.findById(1L)).thenReturn(Optional.of(alarm(AlarmType.RECURRING)));

        firing.run(due(false));

        verify(schedule).cancelSnoozeSetBy(1, 4, NOW);
        verifyNoInteractions(notifications);
    }

    @Test
    void aOneOffWhoseSwitchingOffHangsIsOwed() throws Exception {
        when(alarms.findById(1L)).thenReturn(Optional.of(alarm(AlarmType.ONE_OFF)));
        when(alarms.disableIfOfType(1L, AlarmType.ONE_OFF, DISABLED_ON, DISABLED_AT))
            .thenAnswer(call -> held(0));

        finishes(() -> firing.run(due(false)));

        assertThat(ledger.owed(1)).contains(DUE);
        assertThat(ledger.inFlight(1)).isFalse();
    }

    @Test
    void aStopWhileTheDatabaseHangsAnswersWithWhatTheEngineSaid() throws Exception {
        engine.sessions.put(4L, List.of(FakeEngine.wake(1, SessionPhase.values()[0])));
        when(alarms.markStopped(1L, 4L, NOW)).thenAnswer(call -> held(1));
        List<StopOutcome> answered = new ArrayList<>();

        finishes(() -> answered.add(service.stop(4, 1).join()));

        assertThat(answered).containsExactly(StopOutcome.QUIET);
        assertThat(engine.calls).containsExactly("stopWake 1");
        assertThat(told).containsExactly(4L);
    }

    @Test
    void aStopIsNotStuckBehindALockThatAHungCallHolds() throws Exception {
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
    void aStopThatLandsAsTheFiringIsHandedOverStopsTheEngineAgain() {
        when(alarms.findById(1L)).thenReturn(Optional.of(alarm(AlarmType.RECURRING)));
        FakeEngine stopped = new FakeEngine() {
            @Override
            public CompletableFuture<FiringResult> fire(long alarmId, long userId, Instant at) {
                ledger.callOff(userId, alarmId, NOW);
                return super.fire(alarmId, userId, at);
            }
        };

        firing(bound, stopped).run(due(false));

        assertThat(stopped.calls).containsExactly("fire 1", "stopWake 1");
    }

    @Test
    void aSnoozeIsRefusedInTimeWhenTheDatabaseHangs() throws Exception {
        refusedInTime(() -> service.snooze(4, 1));
    }

    @Test
    void cancellingASnoozeIsRefusedInTimeWhenTheDatabaseHangs() throws Exception {
        refusedInTime(() -> service.cancelSnooze(4, 1));
    }

    private void refusedInTime(Runnable asked) throws Exception {
        when(alarms.findByIdAndUserId(1L, 4L)).thenAnswer(call -> held(Optional.empty()));

        finishes(() -> assertThatThrownBy(asked::run).isInstanceOf(QueryTimeoutException.class));
    }

    @Test
    void aThreadInterruptedAsItWaitsForTheStoreOrALockStaysInterrupted() {
        for (Runnable wait : List.<Runnable>of(() -> bound.get(() -> held("")), () -> locks.run(1, () -> { }))) {
            Thread.currentThread().interrupt();

            assertThatThrownBy(wait::run).isInstanceOf(QueryTimeoutException.class);
            assertThat(Thread.interrupted()).isTrue();
        }
    }

    @Test
    void anAlarmIsInFlightOnlyForItself() {
        ledger.began(4, 1);

        assertThat(ledger.inFlight(2)).isFalse();
        assertThat(ledger.inFlight(1)).isTrue();
        assertThat(ledger.inFlight(5, 1)).isFalse();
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
}
