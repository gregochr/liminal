package org.gregochr.liminal.service.live;

import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.repository.AlarmRepository;
import org.gregochr.liminal.service.alarm.AlarmSchedule;
import org.gregochr.liminal.service.engine.EngineSession;
import org.gregochr.liminal.service.engine.SessionPhase;
import org.gregochr.liminal.service.settings.SettingsService;
import org.gregochr.liminal.service.settings.SettingsView;
import org.gregochr.liminal.support.FakeEngine;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class StateAssemblerTest {

    private static final Instant EARLY = Instant.parse("2026-03-02T06:00:00Z");
    private static final Instant LATE = Instant.parse("2026-03-02T07:00:00Z");

    private final FakeEngine engine = new FakeEngine();
    private final AlarmRepository alarms = mock(AlarmRepository.class);
    private final AlarmSchedule schedule = mock(AlarmSchedule.class);
    private final SettingsService settings = mock(SettingsService.class);
    private final Banners banners = mock(Banners.class);
    private final StateAssembler assembler = new StateAssembler(engine, alarms, schedule, settings, banners);

    private static EngineSession session(Long alarmId, Instant startedAt, SessionPhase phase, int volume) {
        return new EngineSession(alarmId, startedAt, phase, volume, alarmId == null ? null : 40, startedAt, null);
    }

    @Test
    void buildsTheWholePictureWithOnlyTheNewestSessionOfEachKindAndAlarm() {
        engine.sessions.put(1L, List.of(session(9L, EARLY, SessionPhase.ENDED, 1),
            session(null, LATE, SessionPhase.RUNNING, 2), session(null, EARLY, SessionPhase.ENDED, 3),
            session(9L, LATE, SessionPhase.STARTING, 4), session(5L, EARLY, SessionPhase.STOPPING, 5)));
        when(alarms.findByUserId(1L)).thenReturn(List.of(Alarm.builder().id(9L).build(),
            Alarm.builder().id(5L).build()));
        when(schedule.snoozedUntil(5)).thenReturn(Optional.of(LATE));
        when(schedule.snoozedUntil(9)).thenReturn(Optional.empty());
        when(alarms.findByUserIdAndEnabledTrue(1L)).thenReturn(List.of(Alarm.builder().id(9L).build()));
        SettingsView view = new SettingsView(true, List.of(), null, null, 35, "linear", false, List.of());
        when(settings.get(1)).thenReturn(view);
        List<LiveState.Banner> said = List.of(new LiveState.Banner(BannerKind.NO_ALERTS, null));
        when(banners.of(1, view, true)).thenReturn(said);

        LiveState state = assembler.build(1, null);

        assertThat(state.sleep()).isEqualTo(new LiveState.Sleep(SessionPhase.RUNNING, 2, null, LATE, null));
        assertThat(state.wakes()).containsExactly(
            new LiveState.Wake(5, SessionPhase.STOPPING, 5, 40, EARLY, null),
            new LiveState.Wake(9, SessionPhase.STARTING, 4, 40, LATE, null));
        assertThat(state.snoozes()).containsExactly(new LiveState.Snooze(5, LATE));
        assertThat(state.banners()).isEqualTo(said);
    }

    @Test
    void aDatabaseThatIsDownNeverHidesASessionAndKeepsTheRestAsLastSent() {
        engine.sessions.put(1L, List.of(session(9L, LATE, SessionPhase.RUNNING, 4)));
        when(alarms.findByUserId(1L)).thenThrow(new DataAccessResourceFailureException("down"));
        when(alarms.findByUserIdAndEnabledTrue(1L)).thenThrow(new DataAccessResourceFailureException("down"));
        LiveState previous = new LiveState(null, List.of(), List.of(new LiveState.Snooze(5, LATE)),
            List.of(new LiveState.Banner(BannerKind.NOT_SET_UP, null)));

        LiveState state = assembler.build(1, previous);
        LiveState first = assembler.build(1, null);

        assertThat(state.wakes()).hasSize(1);
        assertThat(state.sleep()).isNull();
        assertThat(state.snoozes()).isEqualTo(previous.snoozes());
        assertThat(state.banners()).isEqualTo(previous.banners());
        assertThat(first.snoozes()).isEmpty();
        assertThat(first.banners()).isEmpty();
    }
}
