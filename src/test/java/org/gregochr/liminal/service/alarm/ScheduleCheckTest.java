package org.gregochr.liminal.service.alarm;

import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.model.AlarmType;
import org.junit.jupiter.api.Test;
import org.quartz.JobDetail;
import org.quartz.JobKey;
import org.quartz.SchedulerException;
import org.quartz.Trigger;
import org.quartz.TriggerKey;

import java.time.Instant;
import java.time.LocalTime;
import java.util.Date;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

class ScheduleCheckTest extends ScheduleCheckFixture {

    /** Puts the trigger back to a start in the past, as though its firing were missed. */
    private Date missed(long id) throws SchedulerException {
        Date past = Date.from(Instant.parse("2020-01-01T07:00:00Z"));
        JobDetail job = quartz.getJobDetail(JobKey.jobKey("alarm-" + id, "alarms"));
        Trigger old = trigger(id);
        quartz.scheduleJob(job, java.util.Set.of(old.getTriggerBuilder().startAt(past).build()), true);
        return trigger(id).getNextFireTime();
    }

    @Test
    void anEnabledAlarmWithNoScheduleGetsOne() throws SchedulerException {
        stored(alarm(1, true));

        check.run();

        assertThat(trigger(1)).isNotNull();
        JobDetail job = quartz.getJobDetail(JobKey.jobKey("alarm-1", "alarms"));
        assertThat(job.requestsRecovery()).isTrue();
        assertThat(job.getJobDataMap().getLong("userId")).isEqualTo(4L);
        assertThat(trigger(1).getMisfireInstruction()).isEqualTo(Trigger.MISFIRE_INSTRUCTION_IGNORE_MISFIRE_POLICY);
    }

    @Test
    void aScheduleThatIsRightIsNotTouchedSoAMissedFiringSurvives() throws SchedulerException {
        stored(alarm(1, true));
        check.run();
        Date due = missed(1);

        check.run();

        assertThat(trigger(1).getNextFireTime()).isEqualTo(due);
        assertThat(due).isBefore(new Date());
    }

    @Test
    void aScheduleBuiltFromSomethingElseOrWithoutItsTriggerIsRebuilt() throws SchedulerException {
        Alarm alarm = alarm(1, true);
        stored(alarm);
        check.run();
        missed(1);
        alarm.setWakeTime(LocalTime.of(8, 0));

        check.run();
        assertThat(trigger(1).getNextFireTime()).isAfter(new Date());

        quartz.unscheduleJob(TriggerKey.triggerKey("trigger-1", "alarms"));
        check.run();
        assertThat(trigger(1)).isNotNull();
    }

    @Test
    void jobsWithoutAnEnabledAlarmGoButASnoozeStaysWhileItsAlarmExists() throws SchedulerException {
        Instant later = Instant.parse("2040-01-01T00:00:00Z");
        stored(alarm(1, true), alarm(2, true));
        check.run();
        schedule.snooze(2, 4, later, later.minusSeconds(540));
        schedule.snooze(3, 4, later, later.minusSeconds(540));
        stored(alarm(1, false), alarm(2, false));
        when(alarms.findById(3L)).thenReturn(Optional.empty());

        check.run();

        assertThat(trigger(1)).isNull();
        assertThat(trigger(2)).isNull();
        assertThat(schedule.snoozedUntil(2)).contains(later);
        assertThat(schedule.snoozedUntil(3)).isEmpty();
        assertThat(schedule.alarmIds()).containsExactly(2L);
    }

    @Test
    void aSnoozeWithNoTriggerIsRemoved() throws SchedulerException {
        stored(alarm(1, false));
        Instant far = Instant.parse("2040-01-01T00:00:00Z");
        schedule.snooze(1, 4, far, far.minusSeconds(540));
        JobDetail job = quartz.getJobDetail(JobKey.jobKey("snooze-1", "snooze"));
        quartz.deleteJob(job.getKey());
        quartz.addJob(job, true, true);

        check.run();

        assertThat(quartz.checkExists(job.getKey())).isFalse();
    }

    @Test
    void anAlarmBeingGotGoingIsLeftAlone() throws SchedulerException {
        stored(alarm(1, true));
        ledger.began(4, 1);

        check.run();
        assertThat(trigger(1)).isNull();
        ledger.ended(4, 1);
        check.run();

        assertThat(trigger(1)).isNotNull();
    }

    @Test
    void aOneOffThatHasRungButCouldNotBeSwitchedOffIsSwitchedOffNotRungAgain() throws SchedulerException {
        Alarm once = alarm(1, true);
        once.setAlarmType(AlarmType.ONE_OFF);
        once.setDate(java.time.LocalDate.of(2020, 1, 1));
        stored(once);
        ledger.owe(1, Instant.parse("2020-01-01T07:00:00Z"));
        when(alarms.disableIfOfType(1L, AlarmType.ONE_OFF, DISABLED_ON, DISABLED_AT))
            .thenThrow(new IllegalStateException())
            .thenAnswer(call -> {
                once.setEnabled(false);
                return 1;
            });

        check.run();
        // Still on, so there is nothing new to show.
        assertThat(told).isEmpty();
        assertThat(trigger(1)).isNull();
        assertThat(ledger.owed(1)).isPresent();
        check.run();

        assertThat(ledger.owed(1)).isEmpty();
        assertThat(trigger(1)).isNull();
        assertThat(told).containsExactly(once.getUser().getId());
    }

    @Test
    void aOneOffSetForLaterIsScheduledInTheSameCheckThatPaysAnOldFiring() throws SchedulerException {
        Alarm later = alarm(1, true);
        later.setAlarmType(AlarmType.ONE_OFF);
        later.setDate(java.time.LocalDate.of(2030, 1, 1));
        stored(later);
        ledger.owe(1, Instant.parse("2020-01-01T07:00:00Z"));

        check.run();

        assertThat(ledger.owed(1)).isEmpty();
        assertThat(trigger(1)).isNotNull();
    }
}
