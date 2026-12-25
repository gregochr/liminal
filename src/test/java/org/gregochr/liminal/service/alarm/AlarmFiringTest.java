package org.gregochr.liminal.service.alarm;

import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.model.AlarmType;
import org.gregochr.liminal.model.User;
import org.gregochr.liminal.repository.AlarmRepository;
import org.gregochr.liminal.service.engine.Engine;
import org.gregochr.liminal.service.engine.FiringResult;
import org.gregochr.liminal.service.push.NotificationService;
import org.gregochr.liminal.support.FakeEngine;
import org.gregochr.liminal.support.RamQuartz;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.quartz.Scheduler;
import org.quartz.SchedulerException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AlarmFiringTest {

    private static final java.time.LocalDate DISABLED_ON = java.time.LocalDate.of(2026, 3, 2);
    private static final LocalTime DISABLED_AT = LocalTime.of(7, 0);
    private static final Instant NOW = Instant.parse("2026-03-02T12:00:00Z");
    private static final Instant TODAY = Instant.parse("2026-03-02T07:00:00Z");

    private final AlarmRepository alarms = mock(AlarmRepository.class);
    private final NotificationService notifications = mock(NotificationService.class);
    private final FakeEngine engine = new FakeEngine();
    private final AlarmLocks locks = new AlarmLocks();
    private final StoreBound bound = TestBounds.generous();
    private final FiringLedger ledger = new FiringLedger();
    private final List<Long> told = new CopyOnWriteArrayList<>();
    private Scheduler quartz;
    private AlarmSchedule schedule;
    private AlarmFiring firing;

    @BeforeEach
    void setUp() {
        quartz = RamQuartz.create();
        AlarmTimes times = AlarmTimesTest.times("UTC");
        PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
        schedule = new AlarmSchedule(quartz, times, manager);
        OneOffs oneOffs = new OneOffs(alarms, times, ledger, manager, bound);
        firing = new AlarmFiring(alarms, schedule, times, locks, ledger, oneOffs, engine, notifications,
            Clock.fixed(NOW, ZoneOffset.UTC), bound, told::add);
    }

    @AfterEach
    void tidy() throws SchedulerException {
        quartz.shutdown();
    }

    private Alarm stored(AlarmType type, boolean enabled) {
        Alarm alarm = Alarm.builder().id(1L).user(User.builder().id(4L).build()).alarmType(type)
            .days(List.of(DayOfWeek.values())).date(LocalDate.of(2026, 3, 2)).wakeTime(LocalTime.of(7, 0))
            .enabled(enabled).build();
        when(alarms.findById(1L)).thenReturn(Optional.of(alarm));
        return alarm;
    }

    private static AlarmFiring.Due due(Instant at, boolean snooze) {
        return new AlarmFiring.Due(1, 9, at, snooze, snooze ? at.toString() : null);
    }

    /** A snooze that is stored, as one that fires is, and its firing. */
    private AlarmFiring.Due snoozeDue() {
        schedule.snooze(1, 4, TODAY, TODAY.minusSeconds(540));
        return due(TODAY, true);
    }

    /** Starts a firing that has to wait for the alarm's lock, held by the caller. */
    private CompletableFuture<Void> queued(AlarmFiring.Due due) {
        CompletableFuture<Void> job = CompletableFuture.runAsync(() -> firing.run(due),
            task -> Thread.ofPlatform().daemon().start(task));
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!locks.lock(1).hasQueuedThreads()) {
            assertThat(System.nanoTime()).isLessThan(until);
            Thread.onSpinWait();
        }
        return job;
    }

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
    void anAlarmIsInFlightUntilEveryFiringOfItHasEnded() {
        ledger.began(4, 3);
        ledger.began(4, 3);

        ledger.ended(4, 3);
        assertThat(ledger.inFlight(3)).isTrue();
        ledger.ended(4, 3);
        assertThat(ledger.inFlight(3)).isFalse();
    }

    @Test
    void aStopSavedWithTheAlarmKeepsWhatHadFallenDueFromRingingButNothingLater() {
        Alarm alarm = stored(AlarmType.RECURRING, true);
        alarm.setStoppedAt(TODAY);

        firing.run(due(TODAY, false));
        firing.run(snoozeDue());
        assertThat(engine.firings).isEmpty();

        alarm.setStoppedAt(TODAY.minusSeconds(1));
        firing.run(due(TODAY, false));
        assertThat(engine.firings).hasSize(1);
    }

    @Test
    void anEarlierStopDoesNotSilenceALaterFiring() {
        stored(AlarmType.RECURRING, true);
        ledger.callOff(9, 1, TODAY.minusSeconds(1));

        firing.run(due(TODAY, false));

        assertThat(engine.firings).hasSize(1);
    }

    @Test
    void aOneOffThatCouldNotBeSwitchedOffIsRememberedAndAFiringIsNoLongerInFlight() {
        stored(AlarmType.ONE_OFF, true);
        when(alarms.disableIfOfType(1L, AlarmType.ONE_OFF, DISABLED_ON, DISABLED_AT))
            .thenThrow(new DataAccessResourceFailureException("x"));

        firing.run(due(TODAY, false));

        assertThat(ledger.owed(1)).contains(TODAY);
        assertThat(ledger.inFlight(1)).isFalse();
    }

    @Test
    void ringsWithTheTimeItWasDueAndTheAlarmsOwner() {
        stored(AlarmType.RECURRING, true);

        firing.run(due(TODAY, false));

        assertThat(engine.firings).singleElement().satisfies(fired -> {
            assertThat(fired.userId()).isEqualTo(4);
            assertThat(fired.due()).isEqualTo(TODAY);
        });
        verify(alarms, never()).disableIfOfType(1L, AlarmType.ONE_OFF, DISABLED_ON, DISABLED_AT);
    }

    @Test
    void aMissedFiringWhoseNextIsAlsoPastDoesNothing() {
        stored(AlarmType.RECURRING, true);

        firing.run(due(TODAY.minusSeconds(86_400), false));

        assertThat(engine.firings).isEmpty();
    }

    @Test
    void aFiringWhoseNextIsStillToComeRingsHoweverLateAndOneDueNowSupersedesIt() {
        Alarm alarm = stored(AlarmType.RECURRING, true);
        alarm.setWakeTime(LocalTime.of(12, 1));
        firing.run(due(Instant.parse("2026-03-01T12:01:00Z"), false));
        assertThat(engine.firings).hasSize(1);

        alarm.setWakeTime(LocalTime.of(12, 0));
        firing.run(due(Instant.parse("2026-03-01T12:00:00Z"), false));
        assertThat(engine.firings).hasSize(1);
    }

    @Test
    void aDisabledAlarmDoesNotRingExceptFromASnooze() {
        stored(AlarmType.RECURRING, false);

        firing.run(due(TODAY, false));
        assertThat(engine.firings).isEmpty();
        firing.run(snoozeDue());
        assertThat(engine.firings).hasSize(1);
    }

    @Test
    void aDeletedAlarmDoesNotRing() {
        when(alarms.findById(1L)).thenReturn(Optional.empty());

        firing.run(due(TODAY, false));
        firing.run(snoozeDue());

        assertThat(engine.firings).isEmpty();
    }

    @Test
    void anAlarmThatCannotBeReadRingsForTheUserKeptInTheJob() {
        when(alarms.findById(1L)).thenThrow(new DataAccessResourceFailureException("down"));

        firing.run(due(TODAY, false));

        assertThat(engine.firings).singleElement().satisfies(fired -> assertThat(fired.userId()).isEqualTo(9));
        verifyNoInteractions(notifications);
    }

    @Test
    void aFiringCancelsAWaitingSnooze() {
        stored(AlarmType.RECURRING, true);
        schedule.snooze(1, 4, NOW.plusSeconds(60), NOW.minusSeconds(480));

        firing.run(due(TODAY, false));

        assertThat(schedule.snoozedUntil(1)).isEmpty();
    }

    @Test
    void aScheduleThatCannotBeReadStillRingsAlarmAndSnooze() throws SchedulerException {
        stored(AlarmType.RECURRING, true);
        quartz.shutdown();

        firing.run(due(TODAY, false));
        firing.run(due(TODAY, true));

        assertThat(engine.firings).hasSize(2);
    }

    @Test
    void anEngineThatFailsIsSaidOnThePhone() {
        stored(AlarmType.RECURRING, true);
        engine.failure = new IllegalStateException("broken");

        firing.run(due(TODAY, false));

        verify(notifications).alert(9L, "Alarm failed", "liminal could not start your alarm.");
    }

    @Test
    void aFiringIsLetGoThoughEvenItsFailureCannotBeTold() {
        // Unreadable, so it rings for the user the job carries.
        when(alarms.findById(1L)).thenThrow(new IllegalStateException("down"));
        Engine broken = mock(Engine.class);
        when(broken.fire(1, 9, NOW)).thenThrow(new IllegalStateException("no engine"));
        doThrow(new IllegalStateException("no push")).when(notifications)
            .alert(9, "Alarm failed", "liminal could not start your alarm.");
        AlarmTimes times = AlarmTimesTest.times("UTC");
        AlarmFiring failing = new AlarmFiring(alarms, schedule, times, locks, ledger,
            new OneOffs(alarms, times, ledger, mock(PlatformTransactionManager.class), bound), broken, notifications,
            Clock.fixed(NOW, ZoneOffset.UTC), bound, told::add);

        assertThatThrownBy(() -> failing.run(new AlarmFiring.Due(1, 9, NOW, false, null)))
            .hasMessage("no push");

        assertThat(ledger.inFlight(1)).isFalse();
    }

    @Test
    void theScreensAreToldOnceAFiringIsSettled() {
        firing.run(new AlarmFiring.Due(1, 9, NOW, false, null));

        assertThat(told).containsExactly(9L);
    }

    @Test
    void aOneOffIsSwitchedOffOnceItsFiringIsSettled() {
        stored(AlarmType.ONE_OFF, true);

        firing.run(due(TODAY, false));

        verify(alarms).disableIfOfType(1L, AlarmType.ONE_OFF, DISABLED_ON, DISABLED_AT);
    }

    @Test
    void aOneOffMovedToLaterWhileRingingStaysOn() {
        Alarm alarm = stored(AlarmType.ONE_OFF, true);
        alarm.setDate(LocalDate.of(2026, 3, 3));

        firing.run(due(TODAY, false));

        verify(alarms, never()).disableIfOfType(1L, AlarmType.ONE_OFF, DISABLED_ON, DISABLED_AT);
    }

    /** A firing of the schedule built from the alarm as it is now. */
    private static AlarmFiring.Due scheduled(Alarm alarm) {
        return new AlarmFiring.Due(1, 4, TODAY, false, AlarmTimesTest.times("UTC").fingerprint(alarm));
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
    void aFiringThatCarriesNoNoteOfTheTimeItWasBuiltForStillRings() {
        stored(AlarmType.RECURRING, true);

        firing.run(due(TODAY, false));

        assertThat(engine.firings).hasSize(1);
    }

    @Test
    void anAlarmChangedInAllButItsTimeStillRings() {
        Alarm alarm = stored(AlarmType.RECURRING, true);
        AlarmFiring.Due due = scheduled(alarm);
        alarm.setTargetVolume(12);

        firing.run(due);

        assertThat(engine.firings).hasSize(1);
    }

    @Test
    void anotherUsersStopDoesNotKeepAnAlarmFromRinging() {
        Alarm alarm = stored(AlarmType.RECURRING, true);
        ledger.callOff(5, 1, NOW);

        firing.run(scheduled(alarm));

        assertThat(engine.firings).hasSize(1);
    }

    @Test
    void aOneOffThatCannotBeSwitchedOffDoesNotFailTheJob() {
        stored(AlarmType.ONE_OFF, true);
        when(alarms.disableIfOfType(1L, AlarmType.ONE_OFF, DISABLED_ON, DISABLED_AT))
            .thenThrow(new DataAccessResourceFailureException("x"));

        firing.run(due(TODAY, false));

        assertThat(engine.firings).hasSize(1);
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

    @Test
    void aFiringThatShouldNotRingIsNotToldAsAFailure() {
        stored(AlarmType.RECURRING, false);
        firing.run(due(TODAY, false));
        ledger.callOff(9, 1, NOW);
        firing.run(due(TODAY, false));

        assertThat(engine.firings).isEmpty();
        verifyNoInteractions(notifications);
    }
}
