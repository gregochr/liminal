package org.gregochr.liminal.service.alarm;

import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.model.AlarmType;
import org.gregochr.liminal.model.User;
import org.gregochr.liminal.repository.AlarmRepository;
import org.gregochr.liminal.repository.UserRepository;
import org.gregochr.liminal.service.push.NotificationService;
import org.gregochr.liminal.support.FakeEngine;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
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
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * A database or schedule that hangs, rather than fails, on the paths that ring, stop and snooze an alarm. The call is
 * held at a latch that is opened only when the test ends, and what waits for it is given a time far beyond its bound.
 */
abstract class HungDatabaseFixture {

    static final Instant NOW = Instant.parse("2026-03-02T12:00:00Z");
    static final Instant DUE = Instant.parse("2026-03-02T07:00:00Z");
    static final Duration SHORT = Duration.ofMillis(100);
    static final LocalDate DISABLED_ON = LocalDate.of(2026, 3, 2);
    static final LocalTime DISABLED_AT = LocalTime.of(7, 0);

    final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    final AlarmRepository alarms = mock(AlarmRepository.class);
    final AlarmSchedule schedule = mock(AlarmSchedule.class);
    final PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
    final FakeEngine engine = new FakeEngine();
    final FiringLedger ledger = new FiringLedger();
    final AlarmLocks locks = new AlarmLocks(SHORT);
    final StoreBound bound = new StoreBound(TestBounds.THREADS, SHORT);
    final CountDownLatch hung = new CountDownLatch(1);
    final CountDownLatch reached = new CountDownLatch(1);
    final List<Long> told = new ArrayList<>();
    AlarmFiring firing;
    AlarmService service;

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

    AlarmFiring firing(StoreBound store, FakeEngine to) {
        AlarmTimes times = AlarmTimesTest.times("UTC");
        OneOffs oneOffs = new OneOffs(alarms, times, ledger, manager, store);
        return new AlarmFiring(alarms, schedule, times, locks, ledger, oneOffs, to,
            mock(NotificationService.class), clock, store);
    }

    static Alarm alarm(AlarmType type) {
        return Alarm.builder().id(1L).user(User.builder().id(4L).build()).alarmType(type)
            .days(List.of(DayOfWeek.values())).date(DISABLED_ON).wakeTime(DISABLED_AT).enabled(true).build();
    }

    <T> T never(T then) throws InterruptedException {
        reached.countDown();
        hung.await();
        return then;
    }

    static AlarmFiring.Due due(boolean snooze) {
        return new AlarmFiring.Due(1, 4, DUE, snooze, snooze ? "mark" : null);
    }

    static CompletableFuture<Void> started(Runnable work) {
        return CompletableFuture.runAsync(work, TestBounds.THREADS);
    }

    static void finishes(Runnable work) throws Exception {
        started(work).get(5, TimeUnit.SECONDS);
    }

    void rangForItsOwner() {
        assertThat(engine.firings).singleElement().satisfies(fired -> assertThat(fired.userId()).isEqualTo(4));
    }
}
