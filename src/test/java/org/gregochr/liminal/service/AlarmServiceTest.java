package org.gregochr.liminal.service;

import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.model.AlarmType;
import org.gregochr.liminal.model.User;
import org.gregochr.liminal.repository.AlarmRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.quartz.SchedulerException;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AlarmServiceTest {

    @Mock private AlarmRepository alarmRepository;
    @Mock private SchedulerService schedulerService;

    private AlarmService service;

    @BeforeEach
    void setUp() {
        service = new AlarmService(alarmRepository, schedulerService);
    }

    // -- CRUD --

    @Test
    void getAlarmsForUser_delegatesToRepository() {
        Alarm alarm = buildAlarm(1L);
        when(alarmRepository.findByUserId(1L)).thenReturn(List.of(alarm));

        List<Alarm> result = service.getAlarmsForUser(1L);

        assertThat(result).containsExactly(alarm);
    }

    @Test
    void getAlarm_returnsOptional() {
        Alarm alarm = buildAlarm(1L);
        when(alarmRepository.findById(1L)).thenReturn(Optional.of(alarm));

        assertThat(service.getAlarm(1L)).contains(alarm);
    }

    @Test
    void createAlarm_savesAndSchedules() throws SchedulerException {
        Alarm alarm = buildAlarm(null);
        Alarm saved = buildAlarm(1L);
        when(alarmRepository.save(alarm)).thenReturn(saved);

        Alarm result = service.createAlarm(alarm);

        assertThat(result.getId()).isEqualTo(1L);
        verify(schedulerService).scheduleAlarm(saved);
    }

    @Test
    void updateAlarm_updatesFieldsAndReschedules() throws SchedulerException {
        Alarm existing = buildAlarm(1L);
        when(alarmRepository.findById(1L)).thenReturn(Optional.of(existing));
        when(alarmRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        Alarm updated = Alarm.builder()
                .alarmType(AlarmType.ONE_OFF)
                .wakeTime(LocalTime.of(9, 0))
                .startVolume(20)
                .targetVolume(70)
                .rampDurationMinutes(15)
                .enabled(false)
                .build();

        Alarm result = service.updateAlarm(1L, updated);

        assertThat(result.getWakeTime()).isEqualTo(LocalTime.of(9, 0));
        assertThat(result.getStartVolume()).isEqualTo(20);
        assertThat(result.getEnabled()).isFalse();
        verify(schedulerService).scheduleAlarm(result);
    }

    @Test
    void updateAlarm_throwsWhenNotFound() {
        when(alarmRepository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.updateAlarm(99L, buildAlarm(null)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("not found");
    }

    @Test
    void deleteAlarm_unschedulesAndDeletes() throws SchedulerException {
        service.deleteAlarm(1L);

        verify(schedulerService).unscheduleAlarm(1L);
        verify(alarmRepository).deleteById(1L);
    }

    @Test
    void setEnabled_updatesAndReschedules() throws SchedulerException {
        Alarm alarm = buildAlarm(1L);
        when(alarmRepository.findById(1L)).thenReturn(Optional.of(alarm));
        when(alarmRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        Alarm result = service.setEnabled(1L, false);

        assertThat(result.getEnabled()).isFalse();
        verify(schedulerService).scheduleAlarm(result);
    }

    @Test
    void setEnabled_throwsWhenNotFound() {
        when(alarmRepository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.setEnabled(99L, true))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // -- Active --

    @Test
    void getActiveAlarmId_delegatesToScheduler() {
        when(schedulerService.getActiveAlarmId()).thenReturn(Optional.of(5L));

        assertThat(service.getActiveAlarmId()).contains(5L);
    }

    // -- Snooze --

    @Test
    void snooze_delegatesToScheduler() throws SchedulerException {
        when(alarmRepository.findById(1L)).thenReturn(Optional.of(buildAlarm(1L)));
        Instant expected = Instant.now().plusSeconds(540);
        when(schedulerService.snooze(1L)).thenReturn(expected);

        Instant result = service.snooze(1L);

        assertThat(result).isEqualTo(expected);
    }

    @Test
    void snooze_throwsWhenAlarmNotFound() {
        when(alarmRepository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.snooze(99L))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void cancelSnooze_delegatesToScheduler() throws SchedulerException {
        service.cancelSnooze(1L);

        verify(schedulerService).cancelSnooze(1L);
    }

    // -- Stop --

    @Test
    void stop_delegatesToScheduler() throws SchedulerException {
        service.stop(1L);

        verify(schedulerService).stop(1L);
    }

    // -- Helpers --

    private Alarm buildAlarm(Long id) {
        return Alarm.builder()
                .id(id)
                .user(User.builder().id(42L).build())
                .alarmType(AlarmType.RECURRING)
                .days(List.of(DayOfWeek.MONDAY, DayOfWeek.FRIDAY))
                .wakeTime(LocalTime.of(7, 30))
                .startVolume(10)
                .targetVolume(60)
                .rampDurationMinutes(30)
                .enabled(true)
                .build();
    }
}
