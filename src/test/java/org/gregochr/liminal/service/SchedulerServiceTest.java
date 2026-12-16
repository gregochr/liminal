package org.gregochr.liminal.service;

import org.gregochr.liminal.properties.SchedulingProperties;
import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.model.AlarmType;
import org.gregochr.liminal.model.PlaybackConfig;
import org.gregochr.liminal.model.User;
import org.gregochr.liminal.repository.AlarmRepository;
import org.gregochr.liminal.repository.PlaybackConfigRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.quartz.CronTrigger;
import org.quartz.JobDetail;
import org.quartz.JobKey;
import org.quartz.Scheduler;
import org.quartz.SchedulerException;
import org.quartz.Trigger;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SchedulerServiceTest {

    // Alarm fixtures default the owning user to this id — deliberately distinct from
    // every alarmId used below so a mixed-up id argument cannot pass by coincidence.
    private static final long DEFAULT_OWNER_ID = 999L;

    @Mock
    private Scheduler scheduler;

    @Mock
    private SonosPlaybackService sonosPlaybackService;

    @Mock
    private SpotifyPlaybackService spotifyPlaybackService;

    @Mock
    private PlaybackConfigRepository configRepository;

    @Mock
    private AlarmRepository alarmRepository;

    @Mock
    private SseEmitterService sseEmitterService;

    private SchedulerService service;

    @BeforeEach
    void setUp() {
        service = new SchedulerService(scheduler, sonosPlaybackService, spotifyPlaybackService, configRepository,
                alarmRepository, sseEmitterService, new SchedulingProperties());
    }

    // -- Scheduling --

    @Test
    void scheduleAlarm_registersRecurringCronJob() throws SchedulerException {
        Alarm alarm = buildRecurringAlarm(3L, LocalTime.of(7, 30), List.of(DayOfWeek.MONDAY, DayOfWeek.FRIDAY));
        when(scheduler.checkExists(eq(new JobKey("alarm-3", "alarms")))).thenReturn(false);

        service.scheduleAlarm(alarm);

        ArgumentCaptor<JobDetail> jobCaptor = ArgumentCaptor.forClass(JobDetail.class);
        ArgumentCaptor<Trigger> triggerCaptor = ArgumentCaptor.forClass(Trigger.class);
        verify(scheduler).scheduleJob(jobCaptor.capture(), triggerCaptor.capture());

        JobDetail jobDetail = jobCaptor.getValue();
        assertThat(jobDetail.getKey()).isEqualTo(new JobKey("alarm-3", "alarms"));
        assertThat(jobDetail.getJobDataMap().getLong(AlarmJob.ALARM_ID_KEY)).isEqualTo(3L);

        Trigger trigger = triggerCaptor.getValue();
        assertThat(trigger).isInstanceOf(CronTrigger.class);
        assertThat(((CronTrigger) trigger).getCronExpression()).isEqualTo("0 30 7 ? * MON,FRI");
    }

    @Test
    void scheduleAlarm_registersOneOffJob() throws SchedulerException {
        Alarm alarm = buildOneOffAlarm(4L, LocalTime.of(8, 0), LocalDate.of(2026, 3, 15));
        when(scheduler.checkExists(eq(new JobKey("alarm-4", "alarms")))).thenReturn(false);

        service.scheduleAlarm(alarm);

        ArgumentCaptor<JobDetail> jobCaptor = ArgumentCaptor.forClass(JobDetail.class);
        ArgumentCaptor<Trigger> triggerCaptor = ArgumentCaptor.forClass(Trigger.class);
        verify(scheduler).scheduleJob(jobCaptor.capture(), triggerCaptor.capture());

        assertThat(jobCaptor.getValue().getKey()).isEqualTo(new JobKey("alarm-4", "alarms"));
        assertThat(jobCaptor.getValue().getJobDataMap().getLong(AlarmJob.ALARM_ID_KEY)).isEqualTo(4L);
        assertThat(triggerCaptor.getValue()).isNotInstanceOf(CronTrigger.class);
    }

    @Test
    void scheduleAlarm_replacesExistingJob() throws SchedulerException {
        Alarm alarm = buildRecurringAlarm(5L, LocalTime.of(7, 0), List.of(DayOfWeek.MONDAY));
        when(scheduler.checkExists(eq(new JobKey("alarm-5", "alarms")))).thenReturn(true);

        service.scheduleAlarm(alarm);

        verify(scheduler).deleteJob(eq(new JobKey("alarm-5", "alarms")));
        verify(scheduler).scheduleJob(any(JobDetail.class), any(Trigger.class));
    }

    @Test
    void scheduleAlarm_unschedulesWhenDisabled() throws SchedulerException {
        Alarm alarm = buildRecurringAlarm(6L, LocalTime.of(7, 0), List.of(DayOfWeek.MONDAY));
        alarm.setEnabled(false);
        when(scheduler.checkExists(eq(new JobKey("alarm-6", "alarms")))).thenReturn(true);

        service.scheduleAlarm(alarm);

        verify(scheduler).deleteJob(eq(new JobKey("alarm-6", "alarms")));
        verify(scheduler, never()).scheduleJob(any(JobDetail.class), any(Trigger.class));
    }

    @Test
    void unscheduleAlarm_deletesExistingJob() throws SchedulerException {
        when(scheduler.checkExists(eq(new JobKey("alarm-8", "alarms")))).thenReturn(true);

        service.unscheduleAlarm(8L);

        verify(scheduler).deleteJob(eq(new JobKey("alarm-8", "alarms")));
    }

    @Test
    void unscheduleAlarm_noopWhenNotExists() throws SchedulerException {
        when(scheduler.checkExists(eq(new JobKey("alarm-9", "alarms")))).thenReturn(false);

        service.unscheduleAlarm(9L);

        verify(scheduler, never()).deleteJob(any(JobKey.class));
    }

    // -- Snooze --

    @Test
    void snooze_schedulesOneOffJobAndReturnsRestartTime() throws SchedulerException {
        Instant before = Instant.now();

        Instant restartTime = service.snooze(7L);

        ArgumentCaptor<JobDetail> jobCaptor = ArgumentCaptor.forClass(JobDetail.class);
        ArgumentCaptor<Trigger> triggerCaptor = ArgumentCaptor.forClass(Trigger.class);
        verify(scheduler).scheduleJob(jobCaptor.capture(), triggerCaptor.capture());

        assertThat(jobCaptor.getValue().getKey()).isEqualTo(new JobKey("snooze-7", "snooze"));
        assertThat(jobCaptor.getValue().getJobDataMap().getLong(AlarmJob.ALARM_ID_KEY)).isEqualTo(7L);
        // Trigger.getStartTime() is a java.util.Date — millisecond precision only
        assertThat(triggerCaptor.getValue().getStartTime().toInstant())
                .isEqualTo(restartTime.truncatedTo(ChronoUnit.MILLIS));
        assertThat(restartTime).isAfter(before);
        assertThat(service.hasPendingSnooze(7L)).isTrue();
    }

    // -- Snooze actually silences the ramp --

    @Test
    void snooze_pausesPlaybackAndEndsTheRunningRamp() throws SchedulerException {
        // The defect: snooze scheduled the restart and left the music playing and climbing,
        // so nine minutes later a second AlarmJob ran against the same alarm.
        PlaybackConfig config = PlaybackConfig.builder()
                .wakeServiceType("CLASSIC_FM")
                .sonosDeviceIds(List.of("player-1"))
                .build();
        service.markActive(7L, new WakeRampState(7L, 42L, 30, 60, 5, 30, 30));
        when(configRepository.findByUserId(42L)).thenReturn(Optional.of(config));

        service.snooze(7L);

        verify(sonosPlaybackService).pause(eq(List.of("player-1")), eq(config));
        assertThat(service.isActive(7L))
                .as("the ramp loop exits on isActive, so the alarm must no longer be active")
                .isFalse();
    }

    @Test
    void snooze_keepsTheRestartTimeItJustRecorded() throws SchedulerException {
        // clearActive() also wipes snoozeRestartTimes, so silencing must not use it —
        // otherwise the UI loses the "restarting at hh:mm" it is about to show.
        service.markActive(7L, new WakeRampState(7L, 42L, 30, 60, 5, 30, 30));

        Instant restartTime = service.snooze(7L);

        // Looked up by USER (42), not alarm (7) — this is what SseController sends to the UI.
        assertThat(service.getSnoozeInfo(42L))
                .as("the UI must still be able to show 'restarting at hh:mm' after silencing")
                .isEqualTo(Map.of("alarmId", 7L, "restartTime", restartTime.toString()));
        assertThat(service.hasPendingSnooze(7L)).isTrue();
    }

    @Test
    void snooze_stillSchedulesWhenThereIsNoActiveRampToSilence() throws SchedulerException {
        // No ramp state in this JVM — nothing to pause, but the restart still matters.
        service.snooze(7L);

        verify(scheduler).scheduleJob(any(JobDetail.class), any(Trigger.class));
        verify(sonosPlaybackService, never()).pause(any(), any());
    }

    @Test
    void clearPendingSnooze_allowsASecondSnoozeAfterTheFirstHasFired() throws SchedulerException {
        service.snooze(7L);
        assertThat(service.hasPendingSnooze(7L)).isTrue();

        // AlarmJob calls this when the snoozed alarm actually fires.
        service.clearPendingSnooze(7L);

        assertThat(service.hasPendingSnooze(7L)).isFalse();
        assertThatCode(() -> service.snooze(7L))
                .as("a second snooze must be accepted once the first has come due")
                .doesNotThrowAnyException();
    }

    @Test
    void snooze_throwsWhenAlreadyPending() throws SchedulerException {
        service.snooze(7L);

        assertThatThrownBy(() -> service.snooze(7L))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already pending");
    }

    @Test
    void cancelSnooze_removesJob() throws SchedulerException {
        service.snooze(7L);
        when(scheduler.checkExists(eq(new JobKey("snooze-7", "snooze")))).thenReturn(true);

        service.cancelSnooze(7L);

        assertThat(service.hasPendingSnooze(7L)).isFalse();
        verify(scheduler).deleteJob(eq(new JobKey("snooze-7", "snooze")));
    }

    @Test
    void cancelSnooze_noopWhenNoPending() throws SchedulerException {
        service.cancelSnooze(99L);

        verify(scheduler, never()).deleteJob(any(JobKey.class));
    }

    // -- Active tracking --

    @Test
    void markActive_tracksAlarm() {
        WakeRampState state = new WakeRampState(7L, 42L, 10, 60, 0, 30, 30);
        service.markActive(7L, state);

        assertThat(service.isActive(7L)).isTrue();
        assertThat(service.getActiveAlarmIdForUser(42L)).contains(7L);
    }

    @Test
    void clearActive_removesTracking() {
        WakeRampState state = new WakeRampState(7L, 42L, 10, 60, 0, 30, 30);
        service.markActive(7L, state);
        service.clearActive(7L);

        assertThat(service.isActive(7L)).isFalse();
        assertThat(service.getActiveAlarmIdForUser(42L)).isEmpty();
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
        WakeRampState state = new WakeRampState(7L, 42L, 10, 60, 0, 30, 30);
        service.markActive(7L, state);
        service.snooze(7L);
        when(scheduler.checkExists(eq(new JobKey("snooze-7", "snooze")))).thenReturn(true);

        service.stop(7L);

        assertThat(service.isActive(7L)).isFalse();
        assertThat(service.hasPendingSnooze(7L)).isFalse();
    }

    @Test
    void stop_pausesSonosPlayback() throws SchedulerException {
        // alarmId 7 belongs to user 42 — the config must be resolved by user, not alarm
        service.markActive(7L, new WakeRampState(7L, 42L, 10, 60, 5, 30, 30));
        PlaybackConfig config = PlaybackConfig.builder()
                .wakeServiceType("CLASSIC_FM")
                .sonosDeviceIds(List.of("player-1"))
                .build();
        when(configRepository.findByUserId(42L)).thenReturn(Optional.of(config));

        service.stop(7L);

        verify(sonosPlaybackService).pause(eq(List.of("player-1")), any());
    }

    @Test
    void stop_pausesSpotifyPlayback() throws SchedulerException {
        service.markActive(7L, new WakeRampState(7L, 42L, 10, 60, 5, 30, 30));
        PlaybackConfig config = PlaybackConfig.builder()
                .wakeServiceType("SPOTIFY")
                .spotifyDeviceId("echo-1")
                .build();
        when(configRepository.findByUserId(42L)).thenReturn(Optional.of(config));

        service.stop(7L);

        verify(spotifyPlaybackService).pause(eq(List.of("echo-1")), any());
    }

    @Test
    void stop_emitsWakeStoppedEvent() throws SchedulerException {
        WakeRampState state = new WakeRampState(1L, 42L, 10, 60, 5, 30, 30);
        service.markActive(1L, state);

        service.stop(1L);

        verify(sseEmitterService).sendToUser(eq(42L), eq("wake:stopped"), eq(Map.of("alarmId", 1L, "reason", "user")));
    }

    @Test
    void stop_withNoActiveRamp_resolvesOwnerFromAlarm() throws SchedulerException {
        // Ramp already finished (state cleared) but the speakers are still playing
        Alarm alarm = buildRecurringAlarm(7L, LocalTime.of(7, 30), List.of(DayOfWeek.MONDAY));
        alarm.setUser(User.builder().id(42L).username("chris").build());
        when(alarmRepository.findById(7L)).thenReturn(Optional.of(alarm));
        PlaybackConfig config = PlaybackConfig.builder()
                .wakeServiceType("CLASSIC_FM")
                .sonosDeviceIds(List.of("player-1"))
                .build();
        when(configRepository.findByUserId(42L)).thenReturn(Optional.of(config));

        service.stop(7L);

        verify(sonosPlaybackService).pause(eq(List.of("player-1")), eq(config));
        verify(sseEmitterService).sendToUser(eq(42L), eq("wake:stopped"), eq(Map.of("alarmId", 7L, "reason", "user")));
    }

    @Test
    void stop_withUnknownAlarm_doesNotPauseAnything() throws SchedulerException {
        when(alarmRepository.findById(99L)).thenReturn(Optional.empty());

        service.stop(99L);

        verifyNoInteractions(sonosPlaybackService, spotifyPlaybackService);
        verify(configRepository, never()).findByUserId(any());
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
                .user(User.builder().id(DEFAULT_OWNER_ID).build())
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
                .user(User.builder().id(DEFAULT_OWNER_ID).build())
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
