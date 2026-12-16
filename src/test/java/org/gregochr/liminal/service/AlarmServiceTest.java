package org.gregochr.liminal.service;

import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.model.AlarmType;
import org.gregochr.liminal.model.User;
import org.gregochr.liminal.repository.AlarmRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.quartz.SchedulerException;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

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

    // -- Ownership: another account must not be able to touch these alarms --
    //
    // Alarm 1 belongs to user 42. User 99 is a second registered account — free to create,
    // since registration is open — and must get a 404 from every id-based operation, never a
    // 403, because a 403 would confirm the id exists and turn the id space into an oracle.

    @Test
    void updateAlarm_rejectsAnAlarmOwnedBySomeoneElse() {
        when(alarmRepository.findByIdAndUserId(1L, 99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.updateAlarm(1L, 99L, buildAlarm(null)))
                .isInstanceOf(AlarmNotFoundException.class);
    }

    @Test
    void deleteAlarm_rejectsAnAlarmOwnedBySomeoneElse() throws Exception {
        when(alarmRepository.findByIdAndUserId(1L, 99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.deleteAlarm(1L, 99L))
                .isInstanceOf(AlarmNotFoundException.class);
        // The destructive call must not have happened either.
        verify(alarmRepository, never()).deleteById(any());
        verify(schedulerService, never()).unscheduleAlarm(any());
    }

    @Test
    void setEnabled_rejectsAnAlarmOwnedBySomeoneElse() throws Exception {
        when(alarmRepository.findByIdAndUserId(1L, 99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.setEnabled(1L, 99L, false))
                .isInstanceOf(AlarmNotFoundException.class);
        verify(alarmRepository, never()).save(any());
    }

    @Test
    void snooze_rejectsAnAlarmOwnedBySomeoneElse() throws Exception {
        when(alarmRepository.findByIdAndUserId(1L, 99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.snooze(1L, 99L))
                .isInstanceOf(AlarmNotFoundException.class);
        verify(schedulerService, never()).snooze(any());
    }

    @Test
    void cancelSnooze_rejectsAnAlarmOwnedBySomeoneElse() throws Exception {
        when(alarmRepository.findByIdAndUserId(1L, 99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.cancelSnooze(1L, 99L))
                .isInstanceOf(AlarmNotFoundException.class);
        verify(schedulerService, never()).cancelSnooze(any());
    }

    @Test
    void stop_rejectsAnAlarmOwnedBySomeoneElse() throws Exception {
        when(alarmRepository.findByIdAndUserId(1L, 99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.stop(1L, 99L))
                .isInstanceOf(AlarmNotFoundException.class);
        // The one that mattered most: stopping someone else's ringing alarm.
        verify(schedulerService, never()).stop(any());
    }

    @Test
    void createAlarm_takesTheOwnerFromThePrincipalNotTheRequestBody() throws Exception {
        // Alarm.user is nullable=false, so the body had to carry a user — and could carry
        // anyone's, creating an alarm on a stranger's speakers.
        User attackerSuppliedVictim = new User();
        attackerSuppliedVictim.setId(7777L);
        Alarm alarm = buildAlarm(null);
        alarm.setUser(attackerSuppliedVictim);
        when(alarmRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        Alarm created = service.createAlarm(alarm, 42L);

        assertThat(created.getUser().getId())
                .as("the owner must come from the authenticated principal")
                .isEqualTo(42L);
    }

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
        when(alarmRepository.findByIdAndUserId(1L, 42L)).thenReturn(Optional.of(alarm));

        assertThat(service.getAlarm(1L, 42L)).contains(alarm);
    }

    @Test
    void createAlarm_savesAndSchedules() throws SchedulerException {
        Alarm alarm = buildAlarm(null);
        Alarm saved = buildAlarm(1L);
        when(alarmRepository.save(alarm)).thenReturn(saved);

        Alarm result = service.createAlarm(alarm, 42L);

        assertThat(result.getId()).isEqualTo(1L);
        verify(schedulerService).scheduleAlarm(saved);
    }

    @Test
    void updateAlarm_updatesFieldsAndReschedules() throws SchedulerException {
        Alarm existing = buildAlarm(1L);
        when(alarmRepository.findByIdAndUserId(1L, 42L)).thenReturn(Optional.of(existing));
        when(alarmRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        Alarm updated = Alarm.builder()
                .alarmType(AlarmType.ONE_OFF)
                .wakeTime(LocalTime.of(9, 0))
                .startVolume(20)
                .targetVolume(70)
                .rampDurationMinutes(15)
                .enabled(false)
                .build();

        Alarm result = service.updateAlarm(1L, 42L, updated);

        assertThat(result.getWakeTime()).isEqualTo(LocalTime.of(9, 0));
        assertThat(result.getStartVolume()).isEqualTo(20);
        assertThat(result.getEnabled()).isFalse();
        verify(schedulerService).scheduleAlarm(result);
    }

    @Test
    void updateAlarm_throwsWhenNotFound() {
        when(alarmRepository.findByIdAndUserId(99L, 42L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.updateAlarm(99L, 42L, buildAlarm(null)))
                .isInstanceOf(AlarmNotFoundException.class)
                .hasMessageContaining("not found");
    }

    @Test
    void deleteAlarm_unschedulesAndDeletes() throws SchedulerException {
        when(alarmRepository.findByIdAndUserId(1L, 42L)).thenReturn(Optional.of(buildAlarm(1L)));
        service.deleteAlarm(1L, 42L);

        verify(schedulerService).unscheduleAlarm(1L);
        verify(alarmRepository).deleteById(1L);
    }

    @Test
    void setEnabled_updatesAndReschedules() throws SchedulerException {
        Alarm alarm = buildAlarm(1L);
        when(alarmRepository.findByIdAndUserId(1L, 42L)).thenReturn(Optional.of(alarm));
        when(alarmRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        Alarm result = service.setEnabled(1L, 42L, false);

        assertThat(result.getEnabled()).isFalse();
        verify(schedulerService).scheduleAlarm(result);
    }

    @Test
    void setEnabled_throwsWhenNotFound() {
        when(alarmRepository.findByIdAndUserId(99L, 42L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.setEnabled(99L, 42L, true))
                .isInstanceOf(AlarmNotFoundException.class);
    }

    // -- Active --

    @Test
    void getActiveAlarmId_delegatesToScheduler() {
        when(schedulerService.getActiveAlarmIdForUser(42L)).thenReturn(Optional.of(5L));

        assertThat(service.getActiveAlarmId(42L)).contains(5L);
    }

    // -- Snooze --

    @Test
    void snooze_delegatesToScheduler() throws SchedulerException {
        when(alarmRepository.findByIdAndUserId(1L, 42L)).thenReturn(Optional.of(buildAlarm(1L)));
        Instant expected = Instant.now().plusSeconds(540);
        when(schedulerService.snooze(1L)).thenReturn(expected);

        Instant result = service.snooze(1L, 42L);

        assertThat(result).isEqualTo(expected);
    }

    @Test
    void snooze_throwsWhenAlarmNotFound() {
        when(alarmRepository.findByIdAndUserId(99L, 42L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.snooze(99L, 42L))
                .isInstanceOf(AlarmNotFoundException.class);
    }

    @Test
    void cancelSnooze_delegatesToScheduler() throws SchedulerException {
        when(alarmRepository.findByIdAndUserId(1L, 42L)).thenReturn(Optional.of(buildAlarm(1L)));
        service.cancelSnooze(1L, 42L);

        verify(schedulerService).cancelSnooze(1L);
    }

    // -- Stop --

    @Test
    void stop_delegatesToScheduler() throws SchedulerException {
        when(alarmRepository.findByIdAndUserId(1L, 42L)).thenReturn(Optional.of(buildAlarm(1L)));
        service.stop(1L, 42L);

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
