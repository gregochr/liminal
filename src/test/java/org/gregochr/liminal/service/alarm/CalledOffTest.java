package org.gregochr.liminal.service.alarm;

import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.model.AlarmType;
import org.gregochr.liminal.model.User;
import org.gregochr.liminal.repository.AlarmRepository;
import org.gregochr.liminal.service.FieldsException;
import org.gregochr.liminal.repository.UserRepository;
import org.gregochr.liminal.service.engine.SessionPhase;
import org.gregochr.liminal.service.push.NotificationService;
import org.gregochr.liminal.support.FakeEngine;
import org.gregochr.liminal.support.RamQuartz;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.quartz.Scheduler;
import org.quartz.SchedulerException;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** What a person has stopped, switched off, deleted or un-snoozed does not ring, whatever the database is doing. */
class CalledOffTest {

    private static final Instant NOW = Instant.parse("2026-03-02T12:00:00Z");
    private static final Instant FELL_DUE = NOW.minusSeconds(30);
    private static final Instant TOMORROW = NOW.plus(Duration.ofDays(1));
    private static final Instant SNOOZE_AT = NOW.plusSeconds(60);
    private static final Instant SET = SNOOZE_AT.minus(AlarmService.SNOOZE);

    private enum Change {
        SWITCH_OFF, EDIT_TO_OFF, DELETE
    }

    private final AtomicReference<Instant> time = new AtomicReference<>(NOW);
    private final AlarmRepository alarms = mock(AlarmRepository.class);
    private final PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
    private final FakeEngine engine = new FakeEngine();
    private final FiringLedger ledger = new FiringLedger();
    private final List<Long> told = new CopyOnWriteArrayList<>();
    private final AlarmLocks locks = new AlarmLocks(Duration.ofMillis(100));
    private final CountDownLatch hung = new CountDownLatch(1);
    private final List<Thread> threads = new CopyOnWriteArrayList<>();
    private final StoreBound bound = new StoreBound(task -> {
        Thread thread = Thread.ofPlatform().daemon().unstarted(task);
        threads.add(thread);
        thread.start();
    }, Duration.ofMillis(200));
    private Scheduler quartz;
    private AlarmSchedule schedule;
    private AlarmFiring firing;
    private AlarmService service;
    private ScheduleCheck check;

    private final Clock clock = new Clock() {
        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return time.get();
        }
    };

    @BeforeEach
    void setUp() {
        quartz = RamQuartz.create();
        AlarmTimes times = AlarmTimesTest.times("UTC");
        schedule = new AlarmSchedule(quartz, times, manager);
        OneOffs oneOffs = new OneOffs(alarms, times, ledger, manager, bound);
        firing = new AlarmFiring(alarms, schedule, times, locks, ledger, oneOffs, engine,
            mock(NotificationService.class), clock, bound, userId -> { });
        service = new AlarmService(alarms, mock(UserRepository.class), schedule, new AlarmRules(times, clock),
            locks, engine, ledger, userId -> { }, clock, manager, bound);
        check = new ScheduleCheck(alarms, schedule, locks, ledger, oneOffs, clock, bound, told::add);
    }

    @AfterEach
    void tidy() throws SchedulerException {
        hung.countDown();
        quartz.shutdown();
    }

    private Alarm stored() {
        Alarm alarm = Alarm.builder().id(1L).user(User.builder().id(4L).build()).alarmType(AlarmType.RECURRING)
            .days(List.of(DayOfWeek.values())).date(LocalDate.of(2026, 3, 2)).wakeTime(LocalTime.of(7, 0))
            .startVolume(5).targetVolume(30).rampDurationMinutes(10).enabled(true).build();
        when(alarms.findById(1L)).thenReturn(Optional.of(alarm));
        when(alarms.findByIdAndUserId(1L, 4L)).thenReturn(Optional.of(alarm));
        when(alarms.save(alarm)).thenReturn(alarm);
        return alarm;
    }

    private void unreadable() {
        when(alarms.findById(1L)).thenThrow(new DataAccessResourceFailureException("down"));
    }

    private static AlarmFiring.Due alarmDue(Instant due) {
        return new AlarmFiring.Due(1, 4, due, false, null);
    }

    /** The snooze's firing, as its job would hand it on. */
    private static AlarmFiring.Due snoozeDue(Instant at, Instant set) {
        return new AlarmFiring.Due(1, 4, at, true, at.toString(), set);
    }

    private boolean rings(AlarmFiring.Due due) {
        engine.firings.clear();
        firing.run(due);
        return !engine.firings.isEmpty();
    }

    private void ringing() {
        engine.sessions.put(4L, List.of(FakeEngine.wake(1, SessionPhase.RUNNING)));
    }

    private void change(Change change) {
        switch (change) {
            case SWITCH_OFF -> service.setEnabled(4, 1, false);
            case EDIT_TO_OFF -> {
                Alarm off = stored();
                off.setEnabled(false);
                service.update(4, 1, off);
            }
            default -> service.delete(4, 1);
        }
    }

    @Test
    void aSnoozeStoppedWhileTheDatabaseIsDownDoesNotRingAndIsCancelledLater() {
        stored();
        schedule.snooze(1, 4, SNOOZE_AT, SET);
        ringing();
        when(alarms.markStopped(1L, 4L, NOW)).thenThrow(new DataAccessResourceFailureException("down"));

        service.stop(4, 1).join();

        assertThat(schedule.snoozedUntil(1)).contains(SNOOZE_AT);
        assertThat(rings(snoozeDue(SNOOZE_AT, SET))).isFalse();
        check.run();
        assertThat(schedule.snoozedUntil(1)).isEmpty();
        assertThat(ledger.cancelsOwed()).isEmpty();
        // The screens showed it as still to come.
        assertThat(told).containsExactly(4L);
    }

    @Test
    void aStopThatFindsTheAlarmBusyStillKeepsItsSnoozeFromRinging() {
        stored();
        schedule.snooze(1, 4, SNOOZE_AT, SET);
        ringing();
        locks.lock(1).lock();
        try {
            CompletableFuture.runAsync(() -> service.stop(4, 1).join(), TestBounds.THREADS).join();
        } finally {
            locks.lock(1).unlock();
        }

        assertThat(schedule.snoozedUntil(1)).contains(SNOOZE_AT);
        assertThat(rings(snoozeDue(SNOOZE_AT, SET))).isFalse();
        check.run();
        assertThat(schedule.snoozedUntil(1)).isEmpty();
    }

    @Test
    void afterARestartTheSavedStopReachesTheSnoozeSetBeforeItAndNoLaterOne() {
        Alarm alarm = stored();
        alarm.setStoppedAt(NOW);
        // Standing in the schedule, and nothing in memory: only the saved stop can hold it back.
        schedule.snooze(1, 4, SNOOZE_AT, SET);

        assertThat(rings(snoozeDue(SNOOZE_AT, SET))).isFalse();
        schedule.snooze(1, 4, TOMORROW, NOW.plusSeconds(1));
        assertThat(rings(snoozeDue(TOMORROW, NOW.plusSeconds(1)))).isTrue();
    }

    @Test
    void aSnoozeSetAfterAStopRingsAndSoDoesTomorrowsFiring() {
        stored();
        ledger.callOff(4, 1, NOW);
        schedule.snooze(1, 4, TOMORROW, NOW.plusSeconds(1));

        check.run();
        assertThat(schedule.snoozedUntil(1)).contains(TOMORROW);
        assertThat(rings(snoozeDue(TOMORROW, NOW.plusSeconds(1)))).isTrue();
        assertThat(rings(alarmDue(TOMORROW))).isTrue();
    }

    @Test
    void aSnoozeThatDoesNotSayWhenItWasSetCountsAsSetASnoozesLengthBeforeItRings() {
        assertThat(snoozeDue(SNOOZE_AT, SET)).isEqualTo(new AlarmFiring.Due(1, 4, SNOOZE_AT, true,
            SNOOZE_AT.toString()));
    }

    @ParameterizedTest
    @EnumSource(Change.class)
    void whatHadFallenDueBeforeAChangeDoesNotRingThoughTheAlarmCannotThenBeRead(Change how) {
        stored();

        change(how);
        unreadable();

        assertThat(rings(alarmDue(FELL_DUE))).isFalse();
        assertThat(rings(snoozeDue(SNOOZE_AT, SET))).isFalse();
        assertThat(ledger.cancelsOwed()).isEmpty();
        assertThat(rings(alarmDue(TOMORROW))).isTrue();
    }

    @Test
    void anAlarmSwitchedOnAgainRingsTheNextTime() {
        stored();
        service.setEnabled(4, 1, false);
        time.set(NOW.plusSeconds(1));
        service.setEnabled(4, 1, true);

        assertThat(rings(alarmDue(TOMORROW))).isTrue();
    }

    @Test
    void aSnoozeCancelledWhileTheDatabaseIsDownDoesNotRingButTheAlarmStill() {
        stored();
        schedule.snooze(1, 4, SNOOZE_AT, SET);
        when(alarms.findByIdAndUserId(1L, 4L)).thenThrow(new DataAccessResourceFailureException("down"));

        assertThatThrownBy(() -> service.cancelSnooze(4, 1)).isInstanceOf(DataAccessException.class);

        assertThat(ledger.cancelsOwed()).containsOnlyKeys(new FiringLedger.Owner(4, 1));
        assertThat(rings(snoozeDue(SNOOZE_AT, SET))).isFalse();
        assertThat(rings(alarmDue(FELL_DUE))).isTrue();
    }

    @Test
    void aCancelThatIsDoneIsNoLongerOwed() {
        stored();
        schedule.snooze(1, 4, SNOOZE_AT, SET);

        service.cancelSnooze(4, 1);
        assertThat(ledger.cancelsOwed()).isEmpty();
        schedule.snooze(1, 4, SNOOZE_AT, SET);
        ringing();
        service.stop(4, 1).join();

        assertThat(schedule.snoozedUntil(1)).isEmpty();
        assertThat(ledger.cancelsOwed()).isEmpty();
    }

    @Test
    void anEditThatIsRefusedStopsNothing() {
        stored();
        ringing();
        Alarm wrong = stored();
        wrong.setEnabled(false);
        wrong.setDays(List.of());

        assertThatThrownBy(() -> service.update(4, 1, wrong)).isInstanceOf(FieldsException.class);

        assertThat(engine.calls).isEmpty();
    }

    @Test
    void theLatestCallOffIsTheOneThatCountsAndAnEarlierCancelDoesNotPayIt() {
        ledger.callOff(4, 1, NOW);
        ledger.callOff(4, 1, NOW.minusSeconds(60));

        ledger.cancelled(4, 1, NOW.minusSeconds(60));

        assertThat(ledger.calledOff(4, 1, false, NOW)).isTrue();
        assertThat(ledger.cancelsOwed()).containsEntry(new FiringLedger.Owner(4, 1), NOW);
    }

    @ParameterizedTest
    @EnumSource(Change.class)
    void aRingingWakeIsStoppedByAChangeThatCannotHaveTheAlarm(Change how) {
        stored();
        ringing();
        locks.lock(1).lock();
        try {
            CompletableFuture<Void> asked = CompletableFuture.runAsync(() -> change(how), TestBounds.THREADS);
            assertThatThrownBy(() -> asked.get(5, TimeUnit.SECONDS)).hasCauseInstanceOf(DataAccessException.class);
        } finally {
            locks.lock(1).unlock();
        }

        assertThat(engine.calls).containsExactly("stopWake 1");
    }

    @Test
    void anotherUsersChangeStopsNothingBeforeItIsRefused() {
        ringing();

        assertThatThrownBy(() -> service.setEnabled(5, 1, false)).isInstanceOf(AlarmNotFoundException.class);

        assertThat(engine.calls).isEmpty();
    }

    @Test
    void aCheckWhoseReadHangsLetsGoOfTheAlarm() throws Exception {
        schedule.set(stored());
        when(alarms.findById(1L)).thenAnswer(call -> {
            hung.await();
            return Optional.empty();
        });

        CompletableFuture<Void> run = CompletableFuture.runAsync(check::run, TestBounds.THREADS);

        assertThatThrownBy(() -> run.get(5, TimeUnit.SECONDS)).hasCauseInstanceOf(IllegalStateException.class);
        assertThat(locks.lock(1).isLocked()).isFalse();
    }

    @Test
    void aStopThatLandsLateLeavesAloneWhatWasAskedForSince() throws InterruptedException {
        stored();
        ringing();
        CountDownLatch reached = new CountDownLatch(1);
        when(alarms.markStopped(1L, 4L, NOW)).thenAnswer(call -> {
            reached.countDown();
            hung.await();
            return 1;
        });
        service.stop(4, 1).join();
        assertThat(reached.await(5, TimeUnit.SECONDS)).isTrue();
        // Since the press: the alarm has rung again, and been snoozed.
        time.set(NOW.plusSeconds(100));
        assertThat(rings(alarmDue(NOW.plusSeconds(100)))).isTrue();
        schedule.snooze(1, 4, TOMORROW, NOW.plusSeconds(100));
        engine.calls.clear();

        hung.countDown();
        for (Thread late : threads) {
            late.join(Duration.ofSeconds(5));
        }

        assertThat(engine.calls).isEmpty();
        assertThat(schedule.snoozedUntil(1)).contains(TOMORROW);
        assertThat(rings(snoozeDue(TOMORROW, NOW.plusSeconds(100)))).isTrue();
    }

    @Test
    void aSnoozePressedOnceTheWakeIsThereSurvivesTheFiringThatMadeIt() {
        stored();
        // In the schedule by the time the firing looks, and set after the engine was handed the firing.
        schedule.snooze(1, 4, TOMORROW, NOW.plusSeconds(1));

        assertThat(rings(alarmDue(FELL_DUE))).isTrue();

        assertThat(schedule.snoozedUntil(1)).contains(TOMORROW);
    }

    @Test
    void aSnoozeStillWaitingAsTheAlarmFiresIsReplacedByIt() {
        stored();
        schedule.snooze(1, 4, TOMORROW, NOW.minusSeconds(1));

        assertThat(rings(alarmDue(FELL_DUE))).isTrue();

        assertThat(schedule.snoozedUntil(1)).isEmpty();
    }

    @Test
    void whatIsTooOldToMatterIsForgotten() {
        ledger.callOff(4, 1, NOW);
        ledger.rang(4, 1, NOW);
        ledger.callOffSnooze(4, 2, NOW);

        ledger.callOff(4, 3, NOW.plus(FiringLedger.KEPT).plusSeconds(1));

        assertThat(ledger.calledOff(4, 1, false, NOW)).isFalse();
        assertThat(ledger.calledOff(4, 2, true, NOW)).isFalse();
        assertThat(ledger.rangSince(4, 1, FELL_DUE)).isFalse();
        assertThat(ledger.cancelsOwed()).containsOnlyKeys(new FiringLedger.Owner(4, 3));
    }

    @Test
    void aLaterCallOffMovesTheTimeOn() {
        ledger.callOff(4, 1, NOW.minusSeconds(60));
        ledger.callOff(4, 1, NOW);

        assertThat(ledger.calledOff(4, 1, false, NOW)).isTrue();
    }

    @Test
    void onlyAFiringDueSinceThenIsOneThatRangSince() {
        ledger.rang(4, 1, NOW.minusSeconds(60));

        assertThat(ledger.rangSince(4, 1, NOW)).isFalse();
        assertThat(ledger.rangSince(4, 1, NOW.minusSeconds(61))).isTrue();
        assertThat(ledger.rangSince(4, 2, NOW.minusSeconds(61))).isFalse();
    }
}
