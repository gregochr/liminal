package org.gregochr.liminal.service.alarm;

import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.model.AlarmType;
import org.gregochr.liminal.service.FieldsException;
import org.gregochr.liminal.service.engine.SessionPhase;
import org.gregochr.liminal.session.StopOutcome;
import org.gregochr.liminal.support.FakeEngine;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.quartz.JobKey;
import org.quartz.SchedulerException;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Map;
import java.util.Arrays;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Creating, changing, switching and deleting alarms. */
class AlarmServiceTest extends AlarmServiceFixture {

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

    @Test
    void aScheduleThatCannotBeWrittenLeavesNoRow() throws SchedulerException {
        quartz.shutdown();

        assertThatThrownBy(() -> service.create(sam, weekly())).isInstanceOf(ScheduleException.class);

        assertThat(alarms.count()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"07:30:12", "07:30:00.000000001", "06:59:59.999999"})
    void aTimeFinerThanAMinuteIsRefusedOnCreateAndOnChange(String time) throws SchedulerException {
        Alarm fine = weekly();
        fine.setWakeTime(LocalTime.parse(time));

        assertThat(refusal(fine)).containsOnly(Map.entry("wakeTime", "Choose a time to the minute, without seconds."));
        assertThat(alarms.count()).isZero();

        long id = service.create(sam, weekly()).getId();
        assertThatThrownBy(() -> service.update(sam, id, fine)).isInstanceOf(FieldsException.class);
        assertThat(alarms.findById(id).orElseThrow().getWakeTime()).isEqualTo(LocalTime.of(7, 30));
        assertThat(scheduled(id)).isEqualTo("0 30 7 ? * MON,FRI");
    }

    @Test
    void theScheduleIsMarkedWithTheTimeThatIsKept() throws SchedulerException {
        long id = service.create(sam, weekly()).getId();

        assertThat(quartz.getJobDetail(JobKey.jobKey("alarm-" + id, "alarms")).getJobDataMap()
            .getString("fingerprint")).contains("|07:30|");
    }

    @Test
    void aDayThatIsEmptyIsRefusedWhateverElseIsThere() {
        Alarm only = weekly();
        only.setDays(Arrays.asList((DayOfWeek) null));
        Alarm among = weekly();
        among.setDays(Arrays.asList(DayOfWeek.MONDAY, null, DayOfWeek.FRIDAY));
        Alarm once = oneOff(LocalDate.of(2026, 3, 3), LocalTime.of(7, 0));
        once.setDays(Arrays.asList((DayOfWeek) null));

        for (Alarm wanted : List.of(only, among, once)) {
            assertThat(refusal(wanted))
                .containsOnly(Map.entry("days", "One of the days is empty. Choose the days again."));
        }
        assertThat(alarms.count()).isZero();
    }

    @Test
    void daysNotSaidAtAllAreOnlyWantedOfARepeatingAlarm() {
        Alarm repeating = weekly();
        repeating.setDays(null);
        Alarm once = oneOff(LocalDate.of(2026, 3, 3), LocalTime.of(7, 0));
        once.setDays(null);

        assertThat(refusal(repeating)).containsOnly(Map.entry("days", "Choose at least one day."));
        assertThat(service.create(sam, once).getDays()).isEmpty();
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
    void aChangeThatLeavesTheAlarmOnKeepsItsSnooze() {
        long id = service.create(sam, weekly()).getId();
        schedule.snooze(id, sam, NOW.plusSeconds(60), NOW.minusSeconds(480));

        engine.sessions.put(sam, List.of(FakeEngine.wake(id, SessionPhase.RUNNING)));

        service.update(sam, id, weekly());
        assertThat(ledger.calledOff(sam, id, false, NOW)).isFalse();
        service.setEnabled(sam, id, true);
        assertThat(ledger.calledOff(sam, id, false, NOW)).isFalse();

        assertThat(engine.calls).isEmpty();
        assertThat(schedule.snoozedUntil(id)).contains(NOW.plusSeconds(60));
    }

    @Test
    void anAlarmThatIsNotThereIsSaidToBeMissingBeforeItsNewSettingsAreJudged() {
        Alarm wrong = weekly();
        wrong.setEnabled(false);
        wrong.setDays(List.of());

        assertThatThrownBy(() -> service.update(sam, 999, wrong)).isInstanceOf(AlarmNotFoundException.class);
    }

    @Test
    void anAlarmIsCreatedOnUnlessItSaysOff() {
        Alarm off = weekly();
        off.setEnabled(false);
        Alarm unsaid = weekly();
        unsaid.setEnabled(null);

        assertThat(service.create(sam, off).getEnabled()).isFalse();
        assertThat(service.create(sam, unsaid).getEnabled()).isTrue();
    }
}
