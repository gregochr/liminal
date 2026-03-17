package org.gregochr.liminal.service;

import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.model.AlarmType;
import org.gregochr.liminal.model.PlaybackConfig;
import org.gregochr.liminal.model.User;
import org.gregochr.liminal.repository.PlaybackConfigRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.quartz.*;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SchedulerServiceTest {

    @Mock
    private Scheduler scheduler;

    @Mock
    private SonosPlaybackService sonosPlaybackService;

    @Mock
    private SpotifyPlaybackService spotifyPlaybackService;

    @Mock
    private PlaybackConfigRepository configRepository;

    @Mock
    private SseEmitterService sseEmitterService;

    private SchedulerService service;

    @BeforeEach
    void setUp() {
        service = new SchedulerService(scheduler, sonosPlaybackService, spotifyPlaybackService, configRepository, sseEmitterService);
    }

    // -- Scheduling --

    @Test
    void scheduleAlarm_registersRecurringCronJob() throws SchedulerException {
        Alarm alarm = buildRecurringAlarm(1L, LocalTime.of(7, 30), List.of(DayOfWeek.MONDAY, DayOfWeek.FRIDAY));
        when(scheduler.checkExists(any(JobKey.class))).thenReturn(false);

        service.scheduleAlarm(alarm);

        verify(scheduler).scheduleJob(any(JobDetail.class), any(Trigger.class));
    }

    @Test
    void scheduleAlarm_registersOneOffJob() throws SchedulerException {
        Alarm alarm = buildOneOffAlarm(2L, LocalTime.of(8, 0), LocalDate.of(2026, 3, 15));
        when(scheduler.checkExists(any(JobKey.class))).thenReturn(false);

        service.scheduleAlarm(alarm);

        verify(scheduler).scheduleJob(any(JobDetail.class), any(Trigger.class));
    }

    @Test
    void scheduleAlarm_replacesExistingJob() throws SchedulerException {
        Alarm alarm = buildRecurringAlarm(1L, LocalTime.of(7, 0), List.of(DayOfWeek.MONDAY));
        when(scheduler.checkExists(any(JobKey.class))).thenReturn(true);

        service.scheduleAlarm(alarm);

        verify(scheduler).deleteJob(any(JobKey.class));
        verify(scheduler).scheduleJob(any(JobDetail.class), any(Trigger.class));
    }

    @Test
    void scheduleAlarm_unschedulesWhenDisabled() throws SchedulerException {
        Alarm alarm = buildRecurringAlarm(1L, LocalTime.of(7, 0), List.of(DayOfWeek.MONDAY));
        alarm.setEnabled(false);
        when(scheduler.checkExists(any(JobKey.class))).thenReturn(true);

        service.scheduleAlarm(alarm);

        verify(scheduler).deleteJob(any(JobKey.class));
        verify(scheduler, never()).scheduleJob(any(JobDetail.class), any(Trigger.class));
    }

    @Test
    void unscheduleAlarm_deletesExistingJob() throws SchedulerException {
        when(scheduler.checkExists(any(JobKey.class))).thenReturn(true);

        service.unscheduleAlarm(1L);

        verify(scheduler).deleteJob(any(JobKey.class));
    }

    @Test
    void unscheduleAlarm_noopWhenNotExists() throws SchedulerException {
        when(scheduler.checkExists(any(JobKey.class))).thenReturn(false);

        service.unscheduleAlarm(1L);

        verify(scheduler, never()).deleteJob(any(JobKey.class));
    }

    // -- Snooze --

    @Test
    void snooze_schedulesOneOffJobAndReturnsRestartTime() throws SchedulerException {
        Instant before = Instant.now();

        Instant restartTime = service.snooze(1L);

        verify(scheduler).scheduleJob(any(JobDetail.class), any(Trigger.class));
        assertThat(restartTime).isAfter(before);
        assertThat(service.hasPendingSnooze(1L)).isTrue();
    }

    @Test
    void snooze_throwsWhenAlreadyPending() throws SchedulerException {
        service.snooze(1L);

        assertThatThrownBy(() -> service.snooze(1L))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already pending");
    }

    @Test
    void cancelSnooze_removesJob() throws SchedulerException {
        service.snooze(1L);
        when(scheduler.checkExists(any(JobKey.class))).thenReturn(true);

        service.cancelSnooze(1L);

        assertThat(service.hasPendingSnooze(1L)).isFalse();
        // deleteJob called for the snooze job
        verify(scheduler).deleteJob(any(JobKey.class));
    }

    @Test
    void cancelSnooze_noopWhenNoPending() throws SchedulerException {
        service.cancelSnooze(99L);

        verify(scheduler, never()).deleteJob(any(JobKey.class));
    }

    // -- Active tracking --

    @Test
    void markActive_tracksAlarm() {
        WakeRampState state = new WakeRampState(1L, 1L, 10, 60, 0, 30, 30);
        service.markActive(1L, state);

        assertThat(service.isActive(1L)).isTrue();
        assertThat(service.getActiveAlarmId()).contains(1L);
    }

    @Test
    void clearActive_removesTracking() {
        WakeRampState state = new WakeRampState(1L, 1L, 10, 60, 0, 30, 30);
        service.markActive(1L, state);
        service.clearActive(1L);

        assertThat(service.isActive(1L)).isFalse();
        assertThat(service.getActiveAlarmId()).isEmpty();
    }

    @Test
    void isActive_returnsFalseForUntracked() {
        assertThat(service.isActive(99L)).isFalse();
    }

    // -- getWakeState --

    @Test
    void getWakeState_returnsNullWhenNoActive() {
        assertThat(service.getWakeState(99L)).isNull();
    }

    @Test
    void getWakeState_returnsStateForUser() {
        WakeRampState state = new WakeRampState(1L, 42L, 10, 60, 5, 30, 30);
        service.markActive(1L, state);

        assertThat(service.getWakeState(42L)).isEqualTo(state);
    }

    // -- getSnoozeInfo --

    @Test
    void getSnoozeInfo_returnsNullWhenNoSnooze() {
        assertThat(service.getSnoozeInfo(1L)).isNull();
    }

    // -- Stop --

    @Test
    void stop_clearsActiveAndCancelsSnooze() throws SchedulerException {
        WakeRampState state = new WakeRampState(1L, 1L, 10, 60, 0, 30, 30);
        service.markActive(1L, state);
        service.snooze(1L);
        when(scheduler.checkExists(any(JobKey.class))).thenReturn(true);

        service.stop(1L);

        assertThat(service.isActive(1L)).isFalse();
        assertThat(service.hasPendingSnooze(1L)).isFalse();
    }

    @Test
    void stop_pausesSonosPlayback() throws SchedulerException {
        PlaybackConfig config = PlaybackConfig.builder()
                .wakeServiceType("CLASSIC_FM")
                .sonosDeviceIds(List.of("player-1"))
                .build();
        when(configRepository.findByUserId(1L)).thenReturn(Optional.of(config));

        service.stop(1L);

        verify(sonosPlaybackService).pause(eq(List.of("player-1")), any());
    }

    @Test
    void stop_pausesSpotifyPlayback() throws SchedulerException {
        PlaybackConfig config = PlaybackConfig.builder()
                .wakeServiceType("SPOTIFY")
                .spotifyDeviceId("echo-1")
                .build();
        when(configRepository.findByUserId(1L)).thenReturn(Optional.of(config));

        service.stop(1L);

        verify(spotifyPlaybackService).pause(eq(List.of("echo-1")), any());
    }

    @Test
    void stop_emitsWakeStoppedEvent() throws SchedulerException {
        WakeRampState state = new WakeRampState(1L, 42L, 10, 60, 5, 30, 30);
        service.markActive(1L, state);

        service.stop(1L);

        verify(sseEmitterService).sendToUser(eq(42L), eq("wake:stopped"), any());
    }

    // -- Cron day mapping --

    @Test
    void toCronDays_mapsSingleDay() {
        assertThat(service.toCronDays(List.of(DayOfWeek.MONDAY))).isEqualTo("MON");
    }

    @Test
    void toCronDays_mapsMultipleDays() {
        String result = service.toCronDays(List.of(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY));
        assertThat(result).isEqualTo("MON,WED,FRI");
    }

    @Test
    void toCronDays_returnsWildcardForEmpty() {
        assertThat(service.toCronDays(List.of())).isEqualTo("*");
        assertThat(service.toCronDays(null)).isEqualTo("*");
    }

    // -- Trigger building --

    @Test
    void buildTrigger_createsSimpleTriggerForOneOff() {
        Alarm alarm = buildOneOffAlarm(1L, LocalTime.of(8, 0), LocalDate.of(2026, 4, 1));

        Trigger trigger = service.buildTrigger(alarm);

        assertThat(trigger).isNotNull();
        assertThat(trigger.getKey().getGroup()).isEqualTo("alarms");
    }

    @Test
    void buildTrigger_createsCronTriggerForRecurring() {
        Alarm alarm = buildRecurringAlarm(1L, LocalTime.of(7, 0), List.of(DayOfWeek.MONDAY));

        Trigger trigger = service.buildTrigger(alarm);

        assertThat(trigger).isInstanceOf(CronTrigger.class);
        CronTrigger cronTrigger = (CronTrigger) trigger;
        assertThat(cronTrigger.getCronExpression()).isEqualTo("0 0 7 ? * MON");
    }

    // -- Helpers --

    private Alarm buildRecurringAlarm(Long id, LocalTime time, List<DayOfWeek> days) {
        return Alarm.builder()
                .id(id)
                .user(User.builder().id(1L).build())
                .alarmType(AlarmType.RECURRING)
                .wakeTime(time)
                .days(days)
                .startVolume(10)
                .targetVolume(60)
                .rampDurationMinutes(30)
                .enabled(true)
                .build();
    }

    private Alarm buildOneOffAlarm(Long id, LocalTime time, LocalDate date) {
        return Alarm.builder()
                .id(id)
                .user(User.builder().id(1L).build())
                .alarmType(AlarmType.ONE_OFF)
                .wakeTime(time)
                .date(date)
                .startVolume(10)
                .targetVolume(60)
                .rampDurationMinutes(30)
                .enabled(true)
                .build();
    }
}
