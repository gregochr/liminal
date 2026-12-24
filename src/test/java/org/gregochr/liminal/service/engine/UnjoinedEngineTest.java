package org.gregochr.liminal.service.engine;

import org.gregochr.liminal.service.UnavailableException;
import org.gregochr.liminal.service.push.NotificationService;
import org.gregochr.liminal.session.StopOutcome;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class UnjoinedEngineTest {

    private final NotificationService notifications = mock(NotificationService.class);
    private final UnjoinedEngine engine = new UnjoinedEngine(notifications);

    @Test
    void anAlarmIsSaidToHaveFailedRatherThanLostInSilence() {
        assertThat(engine.fire(1, 4, Instant.EPOCH)).isCompleted();

        verify(notifications).alert(4, "Alarm failed", "liminal cannot play alarms in this build.");
    }

    @Test
    void playsNothing() {
        engine.resume();
        engine.shutdown();

        assertThat(engine.loaded()).isTrue();

        assertThat(engine.stopWake(1, 1).join()).isEqualTo(StopOutcome.NO_SESSION);
        assertThat(engine.stopSleep(4).join()).isEqualTo(StopOutcome.NO_SESSION);
        assertThat(engine.sessions(4)).isEmpty();
        assertThatThrownBy(() -> engine.startSleep(new SleepOrder(4, List.of(), null, List.of(), 5, "linear")))
            .isInstanceOf(UnavailableException.class);
        assertThat(SessionPhase.RUNNING.live()).isTrue();
        assertThat(SessionPhase.ENDED.live()).isFalse();
    }
}
