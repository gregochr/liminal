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
import org.quartz.Scheduler;
import org.quartz.SchedulerException;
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
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** A firing with a real schedule and ledger, and the database, phone and engine stood in for. */
abstract class AlarmFiringFixture {

    static final LocalDate DISABLED_ON = LocalDate.of(2026, 3, 2);
    static final LocalTime DISABLED_AT = LocalTime.of(7, 0);
    static final Instant NOW = Instant.parse("2026-03-02T12:00:00Z");
    static final Instant TODAY = Instant.parse("2026-03-02T07:00:00Z");

    final AlarmRepository alarms = mock(AlarmRepository.class);
    final NotificationService notifications = mock(NotificationService.class);
    final FakeEngine engine = new FakeEngine();
    final AlarmLocks locks = new AlarmLocks();
    final StoreBound bound = TestBounds.generous();
    final FiringLedger ledger = new FiringLedger();
    final List<Long> told = new CopyOnWriteArrayList<>();
    Scheduler quartz;
    AlarmSchedule schedule;
    AlarmFiring firing;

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

    Alarm stored(AlarmType type, boolean enabled) {
        Alarm alarm = Alarm.builder().id(1L).user(User.builder().id(4L).build()).alarmType(type)
            .days(List.of(DayOfWeek.values())).date(LocalDate.of(2026, 3, 2)).wakeTime(LocalTime.of(7, 0))
            .enabled(enabled).build();
        when(alarms.findById(1L)).thenReturn(Optional.of(alarm));
        return alarm;
    }

    static AlarmFiring.Due due(Instant at, boolean snooze) {
        return new AlarmFiring.Due(1, 9, at, snooze, snooze ? at.toString() : null);
    }

    /** A snooze that is stored, as one that fires is, and its firing. */
    AlarmFiring.Due snoozeDue() {
        schedule.snooze(1, 4, TODAY, TODAY.minusSeconds(540));
        return due(TODAY, true);
    }

    /** Starts a firing that has to wait for the alarm's lock, held by the caller. */
    CompletableFuture<Void> queued(AlarmFiring.Due due) {
        CompletableFuture<Void> job = CompletableFuture.runAsync(() -> firing.run(due),
            task -> Thread.ofPlatform().daemon().start(task));
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!locks.lock(1).hasQueuedThreads()) {
            assertThat(System.nanoTime()).isLessThan(until);
            Thread.onSpinWait();
        }
        return job;
    }

    /** A firing of the schedule built from the alarm as it is now. */
    static AlarmFiring.Due scheduled(Alarm alarm) {
        return new AlarmFiring.Due(1, 4, TODAY, false, AlarmTimesTest.times("UTC").fingerprint(alarm));
    }
}
