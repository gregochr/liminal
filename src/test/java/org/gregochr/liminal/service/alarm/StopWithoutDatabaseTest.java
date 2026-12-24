package org.gregochr.liminal.service.alarm;

import org.gregochr.liminal.repository.AlarmRepository;
import org.gregochr.liminal.repository.UserRepository;
import org.gregochr.liminal.service.engine.SessionPhase;
import org.gregochr.liminal.session.StopOutcome;
import org.gregochr.liminal.support.FakeEngine;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Clock;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Stop must work for a ringing alarm when the database does not. */
class StopWithoutDatabaseTest {

    private final AlarmRepository alarms = mock(AlarmRepository.class);
    private final AlarmSchedule schedule = mock(AlarmSchedule.class);
    private final FakeEngine engine = new FakeEngine();
    private final AlarmService service = new AlarmService(alarms, mock(UserRepository.class), schedule,
        mock(AlarmRules.class), new AlarmLocks(), engine, Clock.systemUTC(), mock(PlatformTransactionManager.class));

    @Test
    void aWakeTheEngineHoldsForThisUserIsStopped() {
        when(alarms.findByIdAndUserId(7L, 1L)).thenThrow(new DataAccessResourceFailureException("down"));
        engine.sessions.put(1L, List.of(FakeEngine.wake(7, SessionPhase.ENDED)));

        assertThat(service.stop(1, 7).join()).isEqualTo(StopOutcome.QUIET);

        verify(schedule).cancelSnooze(7);
        assertThat(engine.calls).containsExactly("stopWake 7");
    }

    @Test
    void anAlarmNobodyCanShowToBeTheirsIsNotStopped() {
        when(alarms.findByIdAndUserId(7L, 1L)).thenThrow(new DataAccessResourceFailureException("down"));
        engine.sessions.put(1L, List.of(FakeEngine.wake(8, SessionPhase.RUNNING), FakeEngine.sleep(
            SessionPhase.RUNNING)));

        assertThatThrownBy(() -> service.stop(1, 7)).isInstanceOf(DataAccessResourceFailureException.class);

        assertThat(engine.calls).isEmpty();
    }
}
