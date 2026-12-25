package org.gregochr.liminal.service.alarm;

import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.ParameterizedTest;
import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.model.AlarmType;
import org.gregochr.liminal.model.Role;
import org.gregochr.liminal.model.User;
import org.gregochr.liminal.repository.AlarmRepository;
import org.gregochr.liminal.repository.UserRepository;
import org.gregochr.liminal.service.ConflictException;
import org.gregochr.liminal.service.FieldsException;
import org.gregochr.liminal.service.UnavailableException;
import org.gregochr.liminal.service.engine.SessionPhase;
import org.gregochr.liminal.session.StopOutcome;
import org.gregochr.liminal.support.FakeEngine;
import org.gregochr.liminal.support.RamQuartz;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.provider.ValueSource;
import org.quartz.CronTrigger;
import org.quartz.JobKey;
import org.quartz.Scheduler;
import org.quartz.SchedulerException;
import org.quartz.Trigger;
import org.quartz.TriggerKey;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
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
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

/** The alarm calls against a real database and a real Quartz that is not started. */
@DataJpaTest
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class AlarmServiceTest {

    private static final Instant NOW = Instant.parse("2026-03-02T07:00:00Z");

    @Autowired private AlarmRepository alarms;
    @Autowired private UserRepository users;
    @Autowired private PlatformTransactionManager manager;

    private final FakeEngine engine = new FakeEngine();
    private final FiringLedger ledger = new FiringLedger();
    private final List<Long> told = new ArrayList<>();
    private Scheduler quartz;
    private AlarmSchedule schedule;
    private AlarmService service;
    private long sam;
    private long alex;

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

    private long user(String name) {
        return users.save(User.builder().username(name).displayName(name).passwordHash("x").role(Role.USER).build())
            .getId();
    }

    private static Alarm weekly() {
        return Alarm.builder().alarmType(AlarmType.RECURRING).days(List.of(DayOfWeek.FRIDAY, DayOfWeek.MONDAY))
            .date(LocalDate.of(2026, 4, 1)).wakeTime(LocalTime.of(7, 30)).startVolume(5).targetVolume(30)
            .rampDurationMinutes(10).enabled(true).build();
    }

    private static Alarm oneOff(LocalDate date, LocalTime time) {
        return Alarm.builder().alarmType(AlarmType.ONE_OFF).date(date).wakeTime(time).startVolume(5).targetVolume(30)
            .rampDurationMinutes(10).days(List.of(DayOfWeek.MONDAY)).build();
    }

    /** A repeating alarm's cron expression or a one-off's time, or null when there is no schedule. */
    private String scheduled(long alarmId) throws SchedulerException {
        Trigger trigger = quartz.getTrigger(TriggerKey.triggerKey("trigger-" + alarmId, "alarms"));
        if (trigger == null) {
            return null;
        }
        return trigger instanceof CronTrigger cron ? cron.getCronExpression()
            : trigger.getStartTime().toInstant().toString();
    }

    @Test
    void creatingSchedulesItForTheCallerKeepingOnlyWhatBelongsToItsType() throws SchedulerException {
        Alarm created = service.create(sam, weekly());

        Alarm saved = alarms.findByIdAndUserId(created.getId(), sam).orElseThrow();
        assertThat(saved.getDays()).containsExactly(DayOfWeek.MONDAY, DayOfWeek.FRIDAY);
        assertThat(saved.getDate()).isNull();
        assertThat(scheduled(created.getId())).isEqualTo("0 30 7 ? * MON,FRI");
        assertThat(service.list(sam)).extracting(Alarm::getId).containsExactly(created.getId());
        assertThat(service.list(alex)).isEmpty();

        Alarm once = service.create(sam, oneOff(LocalDate.of(2026, 3, 2), LocalTime.of(7, 1)));
        assertThat(once.getDays()).isEmpty();
        assertThat(once.getEnabled()).isTrue();
        assertThat(scheduled(once.getId())).isEqualTo("2026-03-02T07:01:00Z");
    }

    @Test
    void anAlarmThatCouldNeverRingIsRefused() {
        Alarm noDays = weekly();
        noDays.setDays(List.of());
        Alarm noDate = oneOff(null, LocalTime.of(8, 0));
        Alarm past = oneOff(LocalDate.of(2026, 3, 2), LocalTime.of(7, 0));
        Alarm noType = weekly();
        noType.setAlarmType(null);
        Alarm noTime = oneOff(LocalDate.of(2026, 3, 3), null);

        assertThat(refusal(noDays)).containsOnlyKeys("days");
        assertThat(refusal(noDate)).containsOnlyKeys("date");
        assertThat(refusal(past)).containsEntry("date", "That time has already passed.");
        assertThat(refusal(noType)).containsOnlyKeys("alarmType");
        assertThat(refusal(noTime)).containsOnlyKeys("wakeTime");
        assertThat(alarms.count()).isZero();
    }

    private java.util.Map<String, String> refusal(Alarm wanted) {
        return catchThrowableOfType(FieldsException.class, () -> service.create(sam, wanted)).fields();
    }

    @Test
    void aScheduleThatCannotBeWrittenLeavesNoRow() throws SchedulerException {
        quartz.shutdown();

        assertThatThrownBy(() -> service.create(sam, weekly())).isInstanceOf(ScheduleException.class);

        assertThat(alarms.count()).isZero();
    }

    @Test
    void aTimeIsKeptToTheMinuteAndTheScheduleIsMarkedWithWhatIsKept() throws SchedulerException {
        Alarm wanted = weekly();
        wanted.setWakeTime(LocalTime.of(7, 30, 12, 345_678_912));

        long id = service.create(sam, wanted).getId();

        Alarm kept = alarms.findById(id).orElseThrow();
        assertThat(kept.getWakeTime()).isEqualTo(LocalTime.of(7, 30));
        assertThat(quartz.getJobDetail(JobKey.jobKey("alarm-" + id, "alarms")).getJobDataMap()
            .getString("fingerprint")).contains("|07:30|");
    }

    @Test
    void changingReschedulesAndLeavesARunningWakeAlone() throws SchedulerException {
        long id = service.create(sam, weekly()).getId();
        Alarm later = weekly();
        later.setWakeTime(LocalTime.of(9, 0));

        service.update(sam, id, later);

        assertThat(scheduled(id)).isEqualTo("0 0 9 ? * MON,FRI");
        assertThat(engine.calls).isEmpty();
    }

    @Test
    void switchingOffUnschedulesCancelsTheSnoozeAndStopsTheWake() throws SchedulerException {
        long id = service.create(sam, weekly()).getId();
        schedule.snooze(id, sam, NOW.plusSeconds(60), NOW.minusSeconds(480));

        assertThat(service.setEnabled(sam, id, false).getEnabled()).isFalse();

        assertThat(scheduled(id)).isNull();
        assertThat(schedule.snoozedUntil(id)).isEmpty();
        assertThat(engine.calls).containsExactly("stopWake " + id);

        assertThat(service.setEnabled(sam, id, true).getEnabled()).isTrue();
        assertThat(scheduled(id)).isNotNull();
        assertThat(engine.calls).hasSize(1);
    }

    @Test
    void changingToOffDoesTheSame() throws SchedulerException {
        long id = service.create(sam, weekly()).getId();
        schedule.snooze(id, sam, NOW.plusSeconds(60), NOW.minusSeconds(480));
        Alarm off = weekly();
        off.setEnabled(false);

        service.update(sam, id, off);

        assertThat(scheduled(id)).isNull();
        assertThat(schedule.snoozedUntil(id)).isEmpty();
        assertThat(engine.calls).containsExactly("stopWake " + id);
    }

    @Test
    void aPastOneOffCannotBeSwitchedOnButCanBeSwitchedOff() {
        long id = service.create(sam, oneOff(LocalDate.of(2026, 3, 3), LocalTime.of(7, 0))).getId();
        Alarm stored = alarms.findById(id).orElseThrow();
        stored.setDate(LocalDate.of(2026, 3, 1));
        stored.setEnabled(false);
        alarms.save(stored);

        assertThatThrownBy(() -> service.setEnabled(sam, id, true)).isInstanceOf(FieldsException.class);
        assertThat(alarms.findById(id).orElseThrow().getEnabled()).isFalse();
        assertThat(service.setEnabled(sam, id, false).getEnabled()).isFalse();
    }

    @Test
    void deletingRemovesTheRowBothJobsAndTheWake() throws SchedulerException {
        long id = service.create(sam, weekly()).getId();
        schedule.snooze(id, sam, NOW.plusSeconds(60), NOW.minusSeconds(480));

        service.delete(sam, id);

        assertThat(alarms.findById(id)).isEmpty();
        assertThat(schedule.alarmIds()).isEmpty();
        assertThat(engine.calls).containsExactly("stopWake " + id);
    }

    @Test
    void somebodyElsesAlarmIsNotThereAndNothingHappens() {
        long id = service.create(sam, weekly()).getId();

        List<Runnable> calls = List.of(() -> service.update(alex, id, weekly()),
            () -> service.setEnabled(alex, id, false), () -> service.delete(alex, id),
            () -> service.snooze(alex, id), () -> service.cancelSnooze(alex, id), () -> service.stop(alex, id));

        calls.forEach(call -> assertThatThrownBy(call::run).isInstanceOf(AlarmNotFoundException.class));
        assertThat(engine.calls).isEmpty();
        assertThat(alarms.findById(id)).isPresent();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void stoppingADeletedAlarmStillWakingItsOwnerSaysWhatTheEngineDid(boolean onlyFiring) {
        long id = service.create(sam, weekly()).getId();
        service.delete(sam, id);
        engine.calls.clear();
        if (onlyFiring) {
            ledger.began(sam, id);
        } else {
            engine.sessions.put(sam, List.of(FakeEngine.wake(id, SessionPhase.ENDED)));
        }

        assertThat(service.stop(sam, id).join()).isEqualTo(StopOutcome.QUIET);

        assertThat(engine.calls).containsExactly("stopWake " + id, "stopWake " + id);
    }

    @Test
    void anEngineStillLoadingDoesNotMakeAStopOfAnUnknownAlarmASuccess() {
        engine.loaded = false;

        assertThatThrownBy(() -> service.stop(sam, 999)).isInstanceOf(AlarmNotFoundException.class);
    }

    @Test
    void aRingingWakeIsSnoozedForNineMinutesAndThenStopped() {
        long id = service.create(sam, weekly()).getId();
        engine.sessions.put(sam, List.of(FakeEngine.wake(id, SessionPhase.RUNNING)));

        PendingSnooze snooze = service.snooze(sam, id);

        assertThat(snooze).isEqualTo(new PendingSnooze(id, NOW.plusSeconds(540)));
        assertThat(schedule.snoozedUntil(id)).contains(NOW.plusSeconds(540));
        assertThat(engine.calls).containsExactly("stopWake " + id);
        assertThatThrownBy(() -> service.snooze(sam, id)).isInstanceOf(ConflictException.class)
            .hasMessageContaining("already snoozed");

        service.cancelSnooze(sam, id);
        assertThat(schedule.snoozedUntil(id)).isEmpty();
    }

    @Test
    void onlyAWakeThatIsLiveCanBeSnoozed() {
        long id = service.create(sam, weekly()).getId();
        for (List<org.gregochr.liminal.service.engine.EngineSession> sessions : List.of(
                List.<org.gregochr.liminal.service.engine.EngineSession>of(),
                List.of(FakeEngine.wake(id, SessionPhase.ENDED)),
                List.of(FakeEngine.wake(id, SessionPhase.STOPPING)),
                List.of(FakeEngine.wake(id + 1, SessionPhase.RUNNING)),
                List.of(FakeEngine.sleep(SessionPhase.RUNNING)))) {
            engine.sessions.put(sam, sessions);

            assertThatThrownBy(() -> service.snooze(sam, id)).isInstanceOf(ConflictException.class);
        }
        engine.sessions.put(sam, List.of(FakeEngine.wake(id, SessionPhase.STARTING)));
        assertThat(service.snooze(sam, id).alarmId()).isEqualTo(id);
    }

    @Test
    void aSnoozeThatCannotBeStoredLeavesTheMusicPlaying() throws SchedulerException {
        long id = service.create(sam, weekly()).getId();
        engine.sessions.put(sam, List.of(FakeEngine.wake(id, SessionPhase.RUNNING)));
        quartz.shutdown();

        assertThatThrownBy(() -> service.snooze(sam, id)).isInstanceOf(ScheduleException.class);

        assertThat(engine.calls).isEmpty();
    }

    @Test
    void stopCancelsTheSnoozeAndStopsTheWake() {
        long id = service.create(sam, weekly()).getId();
        schedule.snooze(id, sam, NOW.plusSeconds(60), NOW.minusSeconds(480));

        // Calling the snooze off is something stopped, though the engine found it quiet.
        assertThat(service.stop(sam, id).join()).isEqualTo(StopOutcome.STOPPING);

        assertThat(schedule.snoozedUntil(id)).isEmpty();
        assertThat(engine.calls).containsExactly("stopWake " + id);
        assertThat(ledger.calledOff(sam, id, false, NOW)).isTrue();
    }

    @ParameterizedTest
    @CsvSource({"false, QUIET, QUIET", "false, NO_SESSION, NO_SESSION", "true, NO_SESSION, STOPPING",
        "true, OTHER_MUSIC, OTHER_MUSIC"})
    void aPendingSnoozeCountsAsStoppingUnlessTheEngineHasMoreToSay(boolean snoozed, StopOutcome engineSaid,
            StopOutcome said) {
        long id = service.create(sam, weekly()).getId();
        if (snoozed) {
            schedule.snooze(id, sam, NOW.plusSeconds(60), NOW.minusSeconds(480));
        }
        engine.outcome = CompletableFuture.completedFuture(engineSaid);

        assertThat(service.stop(sam, id).join()).isEqualTo(said);
    }

    @ParameterizedTest
    @CsvSource({"STOPPING, QUIET, STOPPING", "STOPPING, NO_SESSION, STOPPING",
        "STOPPING, COULD_NOT_STOP, COULD_NOT_STOP",
        "QUIET, OTHER_MUSIC, OTHER_MUSIC", "NO_SESSION, QUIET, QUIET"})
    void theTwoStopsOfARingingAlarmAreAnsweredAsOne(StopOutcome first, StopOutcome second, StopOutcome said) {
        long id = service.create(sam, weekly()).getId();
        engine.sessions.put(sam, List.of(FakeEngine.wake(id, SessionPhase.RUNNING)));
        engine.outcomes.add(CompletableFuture.completedFuture(first));
        engine.outcomes.add(CompletableFuture.completedFuture(second));

        assertThat(service.stop(sam, id).join()).isEqualTo(said);
    }

    @Test
    void theWakeIsStoppedEvenIfTheSnoozeCannotBeCancelled() throws SchedulerException {
        long id = service.create(sam, weekly()).getId();
        quartz.shutdown();

        assertThatThrownBy(() -> service.stop(sam, id)).isInstanceOf(ScheduleException.class);
        assertThat(engine.calls).hasSize(1);
        assertThatThrownBy(() -> service.delete(sam, id)).isInstanceOf(ScheduleException.class);
        assertThatThrownBy(() -> service.setEnabled(sam, id, false)).isInstanceOf(ScheduleException.class);

        assertThat(engine.calls).hasSize(3).containsOnly("stopWake " + id);
        assertThat(alarms.findById(id).orElseThrow().getEnabled()).isTrue();
    }

    @Test
    void everyChangeIsToldToTheScreensAfterItIsCommitted() {
        List<Long> seen = new ArrayList<>();
        AlarmService telling = new AlarmService(alarms, users, schedule, new AlarmRules(AlarmTimesTest.times("UTC"),
            Clock.fixed(NOW, ZoneOffset.UTC)), new AlarmLocks(), engine, ledger,
            userId -> seen.add(alarms.count() == 0 ? 0 : userId), ticking(), manager,
            TestBounds.generous());
        long id = telling.create(sam, weekly()).getId();
        telling.update(sam, id, weekly());
        telling.setEnabled(sam, id, false);
        telling.setEnabled(sam, id, true);
        engine.sessions.put(sam, List.of(FakeEngine.wake(id, SessionPhase.RUNNING)));
        telling.snooze(sam, id);
        telling.cancelSnooze(sam, id);
        telling.stop(sam, id);

        assertThat(seen).containsExactly(sam, sam, sam, sam, sam, sam, sam);
        engine.sessions.clear();
        telling.delete(sam, id);
        assertThat(seen).endsWith(0L).hasSize(8);
    }

    /** Time that has always moved on since it was last asked, as it has between two presses. */
    private static Clock ticking() {
        AtomicLong asked = new AtomicLong();
        return new Clock() {
            @Override
            public java.time.ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(java.time.ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return NOW.plusMillis(asked.incrementAndGet());
            }
        };
    }

    @Test
    void whileStillStartingUpNothingCanBeSnoozedButStopIsPassedOn() {
        long id = service.create(sam, weekly()).getId();
        engine.loaded = false;

        assertThatThrownBy(() -> service.snooze(sam, id)).isInstanceOf(UnavailableException.class);
        assertThat(service.stop(sam, id).join()).isEqualTo(StopOutcome.QUIET);
        assertThat(engine.calls).contains("stopWake " + id);
    }

    @Test
    void locksAreSharedOutFromAFixedNumber() {
        AlarmLocks locks = new AlarmLocks();

        locks.run(1, () -> {
            assertThat(locks.lock(1).isHeldByCurrentThread()).isTrue();
            assertThat(locks.lock(2).isLocked()).isFalse();
        });

        assertThat(locks.lock(1).isLocked()).isFalse();
        assertThat(locks.lock(1)).isSameAs(locks.lock(1 + AlarmLocks.STRIPES));
        assertThat(locks.lock(-1)).isNotNull();
    }

    @Test
    void anEditThatCouldNeverRingIsRefusedAndChangesNothing() throws SchedulerException {
        long id = service.create(sam, weekly()).getId();

        assertThatThrownBy(() -> service.update(sam, id, oneOff(LocalDate.of(2026, 3, 1), LocalTime.of(7, 0))))
            .isInstanceOf(FieldsException.class);

        assertThat(alarms.findById(id).orElseThrow().getAlarmType()).isEqualTo(AlarmType.RECURRING);
        assertThat(scheduled(id)).isEqualTo("0 30 7 ? * MON,FRI");
    }

    @Test
    void theAlarmAsChangedIsAnswered() {
        long id = service.create(sam, weekly()).getId();
        Alarm later = weekly();
        later.setWakeTime(LocalTime.of(9, 0));

        assertThat(service.update(sam, id, later).getWakeTime()).isEqualTo(LocalTime.of(9, 0));
    }

    @Test
    void switchingOnAndOffIsSaved() {
        long id = service.create(sam, weekly()).getId();

        service.setEnabled(sam, id, false);
        assertThat(alarms.findById(id).orElseThrow().getEnabled()).isFalse();

        service.setEnabled(sam, id, true);
        assertThat(alarms.findById(id).orElseThrow().getEnabled()).isTrue();
    }

    @Test
    void whenAnAlarmWasStoppedIsSavedWithItForARestartToSee() {
        long id = service.create(sam, weekly()).getId();

        service.stop(sam, id).join();

        assertThat(alarms.findById(id).orElseThrow().getStoppedAt()).isEqualTo(NOW);
    }
}
