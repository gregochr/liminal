package org.gregochr.liminal.service.alarm;

import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.model.AlarmType;
import org.gregochr.liminal.model.User;
import org.gregochr.liminal.repository.AlarmRepository;
import org.gregochr.liminal.support.MutableClock;
import org.gregochr.liminal.support.RamQuartz;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.quartz.Scheduler;
import org.quartz.SchedulerException;
import org.quartz.Trigger;
import org.quartz.TriggerKey;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.DayOfWeek;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** A schedule check over an in-memory schedule, with the alarms the test says are stored. */
abstract class ScheduleCheckFixture {

    static final java.time.LocalDate DISABLED_ON = java.time.LocalDate.of(2020, 1, 1);
    static final LocalTime DISABLED_AT = LocalTime.of(7, 0);
    final AlarmRepository alarms = mock(AlarmRepository.class);
    final FiringLedger ledger = new FiringLedger();
    final java.util.List<Long> told = new java.util.ArrayList<>();
    Scheduler quartz;
    AlarmSchedule schedule;
    ScheduleCheck check;

    @BeforeEach
    void setUp() {
        quartz = RamQuartz.create();
        PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
        AlarmTimes times = AlarmTimesTest.times("UTC");
        schedule = new AlarmSchedule(quartz, times, manager);
        check = new ScheduleCheck(alarms, schedule, new AlarmLocks(), ledger,
            new OneOffs(alarms, times, ledger, manager, TestBounds.generous()), new MutableClock(),
            TestBounds.generous(), told::add);
    }

    @AfterEach
    void tidy() throws SchedulerException {
        quartz.shutdown();
    }

    static Alarm alarm(long id, boolean enabled) {
        return Alarm.builder().id(id).user(User.builder().id(4L).build()).alarmType(AlarmType.RECURRING)
            .days(List.of(DayOfWeek.values())).wakeTime(LocalTime.of(7, 0)).enabled(enabled).build();
    }

    void stored(Alarm... stored) {
        when(alarms.findEnabledWithDays())
            .thenReturn(java.util.Arrays.stream(stored).filter(Alarm::getEnabled).toList());
        for (Alarm alarm : stored) {
            when(alarms.findById(alarm.getId())).thenReturn(Optional.of(alarm));
        }
    }

    Trigger trigger(long id) throws SchedulerException {
        return quartz.getTrigger(TriggerKey.triggerKey("trigger-" + id, "alarms"));
    }
}
