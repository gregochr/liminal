package org.gregochr.liminal.service.live;

import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.repository.AlarmRepository;
import org.gregochr.liminal.service.alarm.AlarmSchedule;
import org.gregochr.liminal.service.engine.EngineSession;
import org.gregochr.liminal.service.engine.SessionPhase;
import org.gregochr.liminal.service.settings.SettingsService;
import org.gregochr.liminal.support.FakeEngine;
import org.springframework.dao.DataAccessResourceFailureException;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** A state assembler over mocks, reading on the calling thread. */
abstract class StateAssemblerFixture {

    static final Instant EARLY = Instant.parse("2026-03-02T06:00:00Z");
    static final Instant LATE = Instant.parse("2026-03-02T07:00:00Z");

    final FakeEngine engine = new FakeEngine();
    final AlarmRepository alarms = mock(AlarmRepository.class);
    final AlarmSchedule schedule = mock(AlarmSchedule.class);
    final SettingsService settings = mock(SettingsService.class);
    final Banners banners = mock(Banners.class);
    final StateAssembler assembler = new StateAssembler(engine, alarms, schedule, settings, banners,
        Runnable::run);

    static EngineSession session(Long alarmId, Instant startedAt, SessionPhase phase, int volume) {
        return new EngineSession(alarmId, startedAt, phase, volume, alarmId == null ? null : 40, startedAt, null);
    }

    static Alarm alarm(long id) {
        return Alarm.builder().id(id).build();
    }

    static DataAccessResourceFailureException down() {
        return new DataAccessResourceFailureException("down");
    }

    void snoozed(long userId, long alarmId) {
        when(alarms.findByUserId(userId)).thenReturn(List.of(alarm(alarmId))).thenThrow(down());
        when(schedule.snoozedUntil(alarmId)).thenReturn(Optional.of(LATE));
    }
}
