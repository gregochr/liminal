package org.gregochr.liminal.service.alarm;

import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.support.MutableClock;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.quartz.SchedulerException;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** What fails in one part of a schedule check does not keep the rest from being done. */
@ExtendWith(OutputCaptureExtension.class)
class ScheduleCheckFailureTest extends ScheduleCheckFixture {

    @Test
    void anAlarmThatGoesOnFailingIsLoggedOnce(CapturedOutput output) {
        Alarm broken = alarm(1, true);
        broken.setWakeTime(null);
        stored(broken);

        assertThatThrownBy(() -> check.run()).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> check.run()).isInstanceOf(IllegalStateException.class);

        assertThat(output.getAll().split("schedule could not be checked — alarmId=1", -1)).hasSize(2);
    }

    @Test
    void leftoversThatCannotBeLookedAtDoNotKeepTheAlarmsFromBeingChecked() {
        AlarmSchedule failing = mock(AlarmSchedule.class);
        doThrow(new ScheduleException(new SchedulerException("x"))).when(failing).clearUnreadableLeftovers();
        when(failing.alarmIds()).thenReturn(java.util.Set.of(3L));
        when(alarms.findById(3L)).thenReturn(Optional.empty());

        new ScheduleCheck(alarms, failing, new AlarmLocks(), ledger,
            mock(OneOffs.class), new MutableClock(), TestBounds.generous(), userId -> { }).run();

        verify(failing).cancelSnooze(3L);
    }

    @Test
    void oneAlarmThatFailsDoesNotKeepTheOthersFromBeingChecked() throws SchedulerException {
        Alarm broken = alarm(1, true);
        broken.setWakeTime(null);
        stored(broken, alarm(2, true));

        assertThatThrownBy(() -> check.run()).isInstanceOf(IllegalStateException.class).hasMessageContaining("1 ");

        assertThat(trigger(2)).isNotNull();
    }

    @Test
    void everyCheckClearsTheLeftoversThatCouldStopAllFiring() {
        AlarmSchedule watched = mock(AlarmSchedule.class);
        AlarmTimes times = AlarmTimesTest.times("UTC");

        new ScheduleCheck(alarms, watched, new AlarmLocks(), ledger,
            new OneOffs(alarms, times, ledger, mock(PlatformTransactionManager.class), TestBounds.generous()),
            new MutableClock(), TestBounds.generous(), userId -> { }).run();

        org.mockito.Mockito.verify(watched).clearUnreadableLeftovers();
    }
}
