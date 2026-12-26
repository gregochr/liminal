package org.gregochr.liminal.service.alarm;

import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.model.AlarmType;
import org.gregochr.liminal.model.Role;
import org.gregochr.liminal.model.User;
import org.gregochr.liminal.repository.AlarmRepository;
import org.gregochr.liminal.repository.UserRepository;
import org.gregochr.liminal.service.FieldsException;
import org.gregochr.liminal.support.FakeEngine;
import org.gregochr.liminal.support.RamQuartz;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.quartz.CronTrigger;
import org.quartz.Scheduler;
import org.quartz.SchedulerException;
import org.quartz.Trigger;
import org.quartz.TriggerKey;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.catchThrowableOfType;

/** The alarm calls against a real database and a real Quartz that is not started. */
@DataJpaTest
@Transactional(propagation = Propagation.NOT_SUPPORTED)
abstract class AlarmServiceFixture {

    static final Instant NOW = Instant.parse("2026-03-02T07:00:00Z");

    @Autowired AlarmRepository alarms;
    @Autowired UserRepository users;
    @Autowired PlatformTransactionManager manager;

    final FakeEngine engine = new FakeEngine();
    final FiringLedger ledger = new FiringLedger();
    final List<Long> told = new ArrayList<>();
    Scheduler quartz;
    AlarmSchedule schedule;
    AlarmService service;
    long sam;
    long alex;

    @BeforeEach
    void setUp() {
        quartz = RamQuartz.create();
        AlarmTimes times = AlarmTimesTest.times("UTC");
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        schedule = new AlarmSchedule(quartz, times, manager);
        service = new AlarmService(alarms, users, schedule, new AlarmRules(times, clock), new AlarmLocks(), engine,
            ledger, told::add, clock, manager, TestBounds.generous());
        sam = user("sam");
        alex = user("alex");
    }

    @AfterEach
    void tidy() throws SchedulerException {
        quartz.shutdown();
        alarms.deleteAll();
        users.deleteAll();
    }

    long user(String name) {
        return users.save(User.builder().username(name).displayName(name).passwordHash("x").role(Role.USER).build())
            .getId();
    }

    static Alarm weekly() {
        return Alarm.builder().alarmType(AlarmType.RECURRING).days(List.of(DayOfWeek.FRIDAY, DayOfWeek.MONDAY))
            .date(LocalDate.of(2026, 4, 1)).wakeTime(LocalTime.of(7, 30)).startVolume(5).targetVolume(30)
            .rampDurationMinutes(10).enabled(true).build();
    }

    static Alarm oneOff(LocalDate date, LocalTime time) {
        return Alarm.builder().alarmType(AlarmType.ONE_OFF).date(date).wakeTime(time).startVolume(5).targetVolume(30)
            .rampDurationMinutes(10).days(List.of(DayOfWeek.MONDAY)).build();
    }

    /** A repeating alarm's cron expression or a one-off's time, or null when there is no schedule. */
    String scheduled(long alarmId) throws SchedulerException {
        Trigger trigger = quartz.getTrigger(TriggerKey.triggerKey("trigger-" + alarmId, "alarms"));
        if (trigger == null) {
            return null;
        }
        return trigger instanceof CronTrigger cron ? cron.getCronExpression()
            : trigger.getStartTime().toInstant().toString();
    }

    java.util.Map<String, String> refusal(Alarm wanted) {
        return catchThrowableOfType(FieldsException.class, () -> service.create(sam, wanted)).fields();
    }
}
