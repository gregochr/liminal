package org.gregochr.liminal.service.alarm;

import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.model.AlarmType;
import org.gregochr.liminal.model.User;
import org.gregochr.liminal.repository.AlarmRepository;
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
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AlarmFiringTest {

    private static final Instant NOW = Instant.parse("2026-03-02T12:00:00Z");
    private static final Instant TODAY = Instant.parse("2026-03-02T07:00:00Z");

    private final AlarmRepository alarms = mock(AlarmRepository.class);
    private final NotificationService notifications = mock(NotificationService.class);
    private final FakeEngine engine = new FakeEngine();
    private final AlarmLocks locks = new AlarmLocks();
    private Scheduler quartz;
    private AlarmSchedule schedule;
    private AlarmFiring firing;

    @BeforeEach
    void setUp() {
        quartz = RamQuartz.create();
        AlarmTimes times = AlarmTimesTest.times("UTC");
        schedule = new AlarmSchedule(quartz, times);
        firing = new AlarmFiring(alarms, schedule, times, locks, engine, notifications,
            Clock.fixed(NOW, ZoneOffset.UTC), mock(PlatformTransactionManager.class));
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
        return new AlarmFiring.Due(1, 9, at, snooze);
    }

    @Test
    void ringsWithTheTimeItWasDueAndTheAlarmsOwner() {
        stored(AlarmType.RECURRING, true);

        firing.run(due(TODAY, false));

        assertThat(engine.firings).singleElement().satisfies(fired -> {
            assertThat(fired.userId()).isEqualTo(4);
            assertThat(fired.due()).isEqualTo(TODAY);
        });
        verify(alarms, never()).disableIfOfType(1L, AlarmType.ONE_OFF);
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
        firing.run(due(TODAY, true));
        assertThat(engine.firings).hasSize(1);
    }

    @Test
    void aDeletedAlarmDoesNotRing() {
        when(alarms.findById(1L)).thenReturn(Optional.empty());

        firing.run(due(TODAY, false));
        firing.run(due(TODAY, true));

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
        schedule.snooze(1, 4, NOW.plusSeconds(60));

        firing.run(due(TODAY, false));

        assertThat(schedule.snoozedUntil(1)).isEmpty();
    }

    @Test
    void aScheduleThatCannotBeReadStillRings() throws SchedulerException {
        stored(AlarmType.RECURRING, true);
        quartz.shutdown();

        firing.run(due(TODAY, false));

        assertThat(engine.firings).hasSize(1);
    }

    @Test
    void anEngineThatFailsIsSaidOnThePhone() {
        stored(AlarmType.RECURRING, true);
        engine.failure = new IllegalStateException("broken");

        firing.run(due(TODAY, false));

        verify(notifications).alert(9L, "Alarm failed", "liminal could not start your alarm.");
    }

    @Test
    void aOneOffIsSwitchedOffOnceItsFiringIsSettled() {
        stored(AlarmType.ONE_OFF, true);

        firing.run(due(TODAY, false));

        verify(alarms).disableIfOfType(1L, AlarmType.ONE_OFF);
    }

    @Test
    void aOneOffMovedToLaterWhileRingingStaysOn() {
        Alarm alarm = stored(AlarmType.ONE_OFF, true);
        alarm.setDate(LocalDate.of(2026, 3, 3));

        firing.run(due(TODAY, false));

        verify(alarms, never()).disableIfOfType(1L, AlarmType.ONE_OFF);
    }

    @Test
    void aOneOffThatCannotBeSwitchedOffDoesNotFailTheJob() {
        stored(AlarmType.ONE_OFF, true);
        when(alarms.disableIfOfType(1L, AlarmType.ONE_OFF)).thenThrow(new DataAccessResourceFailureException("x"));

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
        verify(alarms, never()).disableIfOfType(1L, AlarmType.ONE_OFF);

        fired.settled().complete(null);
        job.get(5, TimeUnit.SECONDS);
        verify(alarms).disableIfOfType(1L, AlarmType.ONE_OFF);
    }
}
