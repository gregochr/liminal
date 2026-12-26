package org.gregochr.liminal.service.alarm;

import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.model.AlarmType;
import org.gregochr.liminal.model.User;
import org.gregochr.liminal.repository.AlarmRepository;
import org.gregochr.liminal.repository.UserRepository;
import org.gregochr.liminal.service.engine.SessionPhase;
import org.gregochr.liminal.service.push.NotificationService;
import org.gregochr.liminal.support.FakeEngine;
import org.gregochr.liminal.support.MutableClock;
import org.gregochr.liminal.support.RamQuartz;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.quartz.Scheduler;
import org.quartz.SchedulerException;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** A service, firing and schedule check over one in-memory schedule and ledger, with a clock the test can move. */
abstract class CalledOffFixture {

    static final Instant NOW = Instant.parse("2026-03-02T12:00:00Z");
    static final Instant FELL_DUE = NOW.minusSeconds(30);
    static final Instant TOMORROW = NOW.plus(Duration.ofDays(1));
    static final Instant SNOOZE_AT = NOW.plusSeconds(60);
    static final Instant SET = SNOOZE_AT.minus(AlarmService.SNOOZE);

    enum Change {
        SWITCH_OFF, EDIT_TO_OFF, DELETE
    }

    final MutableClock clock = new MutableClock();
    final AlarmRepository alarms = mock(AlarmRepository.class);
    final PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
    final FakeEngine engine = new FakeEngine();
    final FiringLedger ledger = new FiringLedger();
    final List<Long> told = new CopyOnWriteArrayList<>();
    final AlarmLocks locks = new AlarmLocks(Duration.ofMillis(100));
    final CountDownLatch hung = new CountDownLatch(1);
    final List<Thread> threads = new CopyOnWriteArrayList<>();
    final StoreBound bound = new StoreBound(task -> {
        Thread thread = Thread.ofPlatform().daemon().unstarted(task);
        threads.add(thread);
        thread.start();
    }, Duration.ofMillis(200));
    Scheduler quartz;
    AlarmSchedule schedule;
    AlarmFiring firing;
    AlarmService service;
    ScheduleCheck check;

    @BeforeEach
    void setUp() {
        clock.advance(Duration.between(clock.instant(), NOW));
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

    Alarm stored() {
        Alarm alarm = Alarm.builder().id(1L).user(User.builder().id(4L).build()).alarmType(AlarmType.RECURRING)
            .days(List.of(DayOfWeek.values())).date(LocalDate.of(2026, 3, 2)).wakeTime(LocalTime.of(7, 0))
            .startVolume(5).targetVolume(30).rampDurationMinutes(10).enabled(true).build();
        when(alarms.findById(1L)).thenReturn(Optional.of(alarm));
        when(alarms.findByIdAndUserId(1L, 4L)).thenReturn(Optional.of(alarm));
        when(alarms.save(alarm)).thenReturn(alarm);
        return alarm;
    }

    static AlarmFiring.Due alarmDue(Instant due) {
        return new AlarmFiring.Due(1, 4, due, false, null);
    }

    /** The snooze's firing, as its job would hand it on. */
    static AlarmFiring.Due snoozeDue(Instant at, Instant set) {
        return new AlarmFiring.Due(1, 4, at, true, at.toString(), set);
    }

    boolean rings(AlarmFiring.Due due) {
        engine.firings.clear();
        firing.run(due);
        return !engine.firings.isEmpty();
    }

    void ringing() {
        engine.sessions.put(4L, List.of(FakeEngine.wake(1, SessionPhase.RUNNING)));
    }

    void change(Change change) {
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
}
