package org.gregochr.liminal.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.model.AlarmType;
import org.gregochr.liminal.model.User;
import org.gregochr.liminal.service.AlarmService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AlarmControllerTest {

    @Mock private AlarmService alarmService;

    private AlarmController controller;

    @BeforeEach
    void setUp() {
        controller = new AlarmController(alarmService);
    }

    @Test
    void createAlarm_returns201() throws Exception {
        Alarm alarm = buildAlarm(null);
        Alarm created = buildAlarm(1L);
        when(alarmService.createAlarm(any())).thenReturn(created);

        ResponseEntity<Alarm> response = controller.createAlarm(alarm);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(response.getBody().getId()).isEqualTo(1L);
    }

    @Test
    void updateAlarm_returnsUpdated() throws Exception {
        Alarm updated = buildAlarm(1L);
        when(alarmService.updateAlarm(eq(1L), any())).thenReturn(updated);

        Alarm result = controller.updateAlarm(1L, updated);

        assertThat(result.getId()).isEqualTo(1L);
    }

    @Test
    void deleteAlarm_returns204() throws Exception {
        ResponseEntity<Void> response = controller.deleteAlarm(1L);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        verify(alarmService).deleteAlarm(1L);
    }

    @Test
    void setEnabled_delegatesToService() throws Exception {
        Alarm alarm = buildAlarm(1L);
        alarm.setEnabled(false);
        when(alarmService.setEnabled(1L, false)).thenReturn(alarm);

        Alarm result = controller.setEnabled(1L, Map.of("enabled", false));

        assertThat(result.getEnabled()).isFalse();
    }

    @Test
    void getActiveAlarm_returns200WhenActive() {
        when(alarmService.getActiveAlarmId()).thenReturn(Optional.of(5L));

        ResponseEntity<Map<String, Long>> response = controller.getActiveAlarm();

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).containsEntry("alarmId", 5L);
    }

    @Test
    void getActiveAlarm_returns204WhenNone() {
        when(alarmService.getActiveAlarmId()).thenReturn(Optional.empty());

        ResponseEntity<Map<String, Long>> response = controller.getActiveAlarm();

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
    }

    @Test
    void snooze_returns200WithRestartTime() throws Exception {
        Instant restart = Instant.parse("2026-03-13T08:09:00Z");
        when(alarmService.snooze(1L)).thenReturn(restart);

        ResponseEntity<?> response = controller.snooze(1L);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        @SuppressWarnings("unchecked")
        Map<String, String> body = (Map<String, String>) response.getBody();
        assertThat(body).containsEntry("restartTime", "2026-03-13T08:09:00Z");
    }

    @Test
    void snooze_returns409WhenAlreadyPending() throws Exception {
        when(alarmService.snooze(1L)).thenThrow(new IllegalStateException("Snooze already pending"));

        ResponseEntity<?> response = controller.snooze(1L);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    void cancelSnooze_returns204() throws Exception {
        ResponseEntity<Void> response = controller.cancelSnooze(1L);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        verify(alarmService).cancelSnooze(1L);
    }

    @Test
    void stopAlarm_returns204() throws Exception {
        ResponseEntity<Void> response = controller.stopAlarm(1L);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        verify(alarmService).stop(1L);
    }

    // -- Helpers --

    private Alarm buildAlarm(Long id) {
        return Alarm.builder()
                .id(id)
                .user(User.builder().id(1L).build())
                .alarmType(AlarmType.RECURRING)
                .days(List.of(DayOfWeek.MONDAY))
                .wakeTime(LocalTime.of(7, 30))
                .startVolume(10)
                .targetVolume(60)
                .rampDurationMinutes(30)
                .enabled(true)
                .build();
    }
}
