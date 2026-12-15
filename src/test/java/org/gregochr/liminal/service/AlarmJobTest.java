package org.gregochr.liminal.service;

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
import org.quartz.JobDataMap;
import org.quartz.JobExecutionContext;

import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AlarmJobTest {

    // buildAlarm()'s fixtures fix these apart — a mixed-up alarmId/userId argument
    // must not be able to pass by coincidence.
    private static final long ALARM_ID = 7L;
    private static final long USER_ID = 42L;

    @Mock private AlarmRepository alarmRepository;
    @Mock private PlaybackConfigRepository configRepository;
    @Mock private SonosPlaybackService sonosPlaybackService;
    @Mock private SpotifyPlaybackService spotifyPlaybackService;
    @Mock private SchedulerService schedulerService;
    @Mock private SseEmitterService sseEmitterService;
    @Mock private NotificationService notificationService;
    @Mock private HueService hueService;

    private AlarmJob job;

    @BeforeEach
    void setUp() {
        job = new AlarmJob(alarmRepository, configRepository, sonosPlaybackService, spotifyPlaybackService,
                schedulerService, sseEmitterService, hueService, notificationService) {
            @Override
            void sleep(long millis) {
                // no-op in tests
            }
        };
    }

    // -- executeInternal --

    @Test
    void executeInternal_firesAlarmAndRamps() throws Exception {
        Alarm alarm = buildAlarm(10, 12, 1);
        alarm.setAlarmType(AlarmType.RECURRING);
        PlaybackConfig config = PlaybackConfig.builder()
                .wakeServiceType("CLASSIC_FM")
                .wakeStreamId("classicfm")
                .sonosDeviceIds(List.of("p1"))
                .sonosRefreshToken("saved-refresh-token")
                .sonosHouseholdId("hh-123")
                .build();

        JobExecutionContext ctx = mockContext(ALARM_ID);
        when(alarmRepository.findById(ALARM_ID)).thenReturn(Optional.of(alarm));
        when(configRepository.findByUserId(USER_ID)).thenReturn(Optional.of(config));
        when(schedulerService.isActive(ALARM_ID)).thenReturn(true);

        job.executeInternal(ctx);

        // steps = min(volumeRange=2, rampMinutes=1) = 1
        verify(schedulerService).markActive(eq(ALARM_ID), eq(new WakeRampState(ALARM_ID, USER_ID, 10, 12, 0, 1, 1)));
        verify(sonosPlaybackService).startPlayback(
                eq(new PlaybackSource.Stream("http://media-ice.musicradio.com/ClassicFMMP3")),
                eq(List.of("p1")), eq(config));
        verify(schedulerService).clearActive(ALARM_ID);
    }

    // -- Failure path: the app's only safety net for an alarm that does not play --

    @Test
    void executeInternal_sendsPushNotificationWhenPlaybackFails() throws Exception {
        Alarm alarm = buildAlarm(10, 12, 1);
        PlaybackConfig config = classicFmConfig();

        JobExecutionContext ctx = mockContext(ALARM_ID);
        when(alarmRepository.findById(ALARM_ID)).thenReturn(Optional.of(alarm));
        when(configRepository.findByUserId(USER_ID)).thenReturn(Optional.of(config));
        doThrow(new IllegalStateException("Sonos unreachable"))
                .when(sonosPlaybackService).startPlayback(any(), any(), any());

        job.executeInternal(ctx);

        // The reason is pinned: a notification saying only "alarm failed" is far less useful
        // at 07:00 than one naming the cause.
        verify(notificationService).notifyAlarmFailure(USER_ID, ALARM_ID, "Sonos unreachable");
    }

    @Test
    void executeInternal_sendsPushNotificationWhenPlaybackFailsWithALinkageError() throws Exception {
        // Regression: a dependency upgrade left the vendored Sonos client throwing
        // IncompatibleClassChangeError on every call. That is an Error, not an Exception, so a
        // catch (Exception) handler never ran — the alarm failed with NO push notification and
        // NO wake:failed event, while the finally block still disabled the one-off alarm, so it
        // was recorded as having fired. An alarm that does not play is survivable; one that does
        // not play and tells nobody is the failure this app exists to prevent.
        Alarm alarm = buildAlarm(10, 12, 1);
        JobExecutionContext ctx = mockContext(ALARM_ID);
        when(alarmRepository.findById(ALARM_ID)).thenReturn(Optional.of(alarm));
        when(configRepository.findByUserId(USER_ID)).thenReturn(Optional.of(classicFmConfig()));
        doThrow(new IncompatibleClassChangeError(
                        "Class org.springframework.http.HttpHeaders does not implement "
                                + "the requested interface org.springframework.util.MultiValueMap"))
                .when(sonosPlaybackService).startPlayback(any(), any(), any());

        job.executeInternal(ctx);

        verify(notificationService).notifyAlarmFailure(eq(USER_ID), eq(ALARM_ID),
                contains("does not implement the requested interface"));
    }

    @Test
    void executeInternal_emitsWakeFailedEventWhenPlaybackFailsWithALinkageError() throws Exception {
        Alarm alarm = buildAlarm(10, 12, 1);
        JobExecutionContext ctx = mockContext(ALARM_ID);
        when(alarmRepository.findById(ALARM_ID)).thenReturn(Optional.of(alarm));
        when(configRepository.findByUserId(USER_ID)).thenReturn(Optional.of(classicFmConfig()));
        doThrow(new NoSuchMethodError("org.gregochr.sonos.SonosClient.startStream"))
                .when(sonosPlaybackService).startPlayback(any(), any(), any());

        job.executeInternal(ctx);

        verify(sseEmitterService).sendToUser(eq(USER_ID), eq("wake:failed"),
                eq(Map.of("alarmId", ALARM_ID,
                        "reason", "org.gregochr.sonos.SonosClient.startStream")));
    }

    @Test
    void executeInternal_namesTheErrorClassWhenALinkageErrorCarriesNoMessage() throws Exception {
        // describeFailure falls back to the class name. For a linkage Error that fallback is
        // the only diagnostic the user gets, so it must not read as a blank failure.
        Alarm alarm = buildAlarm(10, 12, 1);
        JobExecutionContext ctx = mockContext(ALARM_ID);
        when(alarmRepository.findById(ALARM_ID)).thenReturn(Optional.of(alarm));
        when(configRepository.findByUserId(USER_ID)).thenReturn(Optional.of(classicFmConfig()));
        doThrow(new NoClassDefFoundError())
                .when(sonosPlaybackService).startPlayback(any(), any(), any());

        job.executeInternal(ctx);

        verify(notificationService).notifyAlarmFailure(USER_ID, ALARM_ID, "NoClassDefFoundError");
    }

    @Test
    void executeInternal_emitsWakeFailedEventWhenPlaybackFails() throws Exception {
        Alarm alarm = buildAlarm(10, 12, 1);
        JobExecutionContext ctx = mockContext(ALARM_ID);
        when(alarmRepository.findById(ALARM_ID)).thenReturn(Optional.of(alarm));
        when(configRepository.findByUserId(USER_ID)).thenReturn(Optional.of(classicFmConfig()));
        doThrow(new IllegalStateException("Sonos unreachable"))
                .when(sonosPlaybackService).startPlayback(any(), any(), any());

        job.executeInternal(ctx);

        verify(sseEmitterService).sendToUser(eq(USER_ID), eq("wake:failed"),
                eq(Map.of("alarmId", ALARM_ID, "reason", "Sonos unreachable")));
    }

    @Test
    void executeInternal_stillClearsActiveStateWhenTheNotificationItselfFails() throws Exception {
        // A push that fails must not turn a wake failure into an unhandled exception, or the
        // finally block never runs and the alarm stays wedged as active forever.
        Alarm alarm = buildAlarm(10, 12, 1);
        JobExecutionContext ctx = mockContext(ALARM_ID);
        when(alarmRepository.findById(ALARM_ID)).thenReturn(Optional.of(alarm));
        when(configRepository.findByUserId(USER_ID)).thenReturn(Optional.of(classicFmConfig()));
        doThrow(new IllegalStateException("Sonos unreachable"))
                .when(sonosPlaybackService).startPlayback(any(), any(), any());
        doThrow(new RuntimeException("APNs down"))
                .when(notificationService).notifyAlarmFailure(anyLong(), anyLong(), anyString());

        job.executeInternal(ctx);

        verify(schedulerService).clearActive(ALARM_ID);
    }

    @Test
    void executeInternal_sendsNoNotificationOnASuccessfulWake() throws Exception {
        Alarm alarm = buildAlarm(10, 12, 1);
        JobExecutionContext ctx = mockContext(ALARM_ID);
        when(alarmRepository.findById(ALARM_ID)).thenReturn(Optional.of(alarm));
        when(configRepository.findByUserId(USER_ID)).thenReturn(Optional.of(classicFmConfig()));
        when(schedulerService.isActive(ALARM_ID)).thenReturn(true);

        job.executeInternal(ctx);

        verifyNoInteractions(notificationService);
    }

    private static PlaybackConfig classicFmConfig() {
        return PlaybackConfig.builder()
                .wakeServiceType("CLASSIC_FM")
                .wakeStreamId("classicfm")
                .sonosDeviceIds(List.of("p1"))
                .sonosRefreshToken("saved-refresh-token")
                .sonosHouseholdId("hh-123")
                .build();
    }

    @Test
    void executeInternal_skipsWhenAlarmNotFound() throws Exception {
        JobExecutionContext ctx = mockContext(99L);
        when(alarmRepository.findById(99L)).thenReturn(Optional.empty());

        job.executeInternal(ctx);

        verify(schedulerService, never()).markActive(anyLong(), any());
    }

    @Test
    void executeInternal_skipsWhenAlarmDisabled() throws Exception {
        Alarm alarm = buildAlarm(10, 60, 30);
        alarm.setEnabled(false);

        JobExecutionContext ctx = mockContext(ALARM_ID);
        when(alarmRepository.findById(ALARM_ID)).thenReturn(Optional.of(alarm));

        job.executeInternal(ctx);

        verify(schedulerService, never()).markActive(anyLong(), any());
    }

    @Test
    void executeInternal_skipsWhenNoConfig() throws Exception {
        Alarm alarm = buildAlarm(10, 60, 30);

        JobExecutionContext ctx = mockContext(ALARM_ID);
        when(alarmRepository.findById(ALARM_ID)).thenReturn(Optional.of(alarm));
        when(configRepository.findByUserId(USER_ID)).thenReturn(Optional.empty());

        job.executeInternal(ctx);

        verify(schedulerService, never()).markActive(anyLong(), any());
    }

    @Test
    void executeInternal_disablesOneOffAfterFiring() throws Exception {
        Alarm alarm = buildAlarm(10, 12, 1);
        alarm.setAlarmType(AlarmType.ONE_OFF);
        PlaybackConfig config = PlaybackConfig.builder()
                .wakeServiceType("CLASSIC_FM")
                .wakeStreamId("classicfm")
                .sonosDeviceIds(List.of("p1"))
                .build();

        JobExecutionContext ctx = mockContext(ALARM_ID);
        when(alarmRepository.findById(ALARM_ID)).thenReturn(Optional.of(alarm));
        when(configRepository.findByUserId(USER_ID)).thenReturn(Optional.of(config));
        when(schedulerService.isActive(ALARM_ID)).thenReturn(true);

        job.executeInternal(ctx);

        assertThat(alarm.getEnabled()).isFalse();
        verify(alarmRepository).save(alarm);
    }

    @Test
    void executeInternal_clearsActiveOnException() throws Exception {
        Alarm alarm = buildAlarm(10, 60, 30);
        PlaybackConfig config = PlaybackConfig.builder()
                .wakeServiceType("CLASSIC_FM")
                .wakeStreamId("classicfm")
                .sonosDeviceIds(List.of("p1"))
                .build();

        JobExecutionContext ctx = mockContext(ALARM_ID);
        when(alarmRepository.findById(ALARM_ID)).thenReturn(Optional.of(alarm));
        when(configRepository.findByUserId(USER_ID)).thenReturn(Optional.of(config));
        doThrow(new RuntimeException("API error")).when(sonosPlaybackService).startPlayback(any(), any(), any());

        job.executeInternal(ctx);

        verify(schedulerService).clearActive(ALARM_ID);
    }

    @Test
    void executeInternal_emitsWakeStartedAndStoppedEvents() throws Exception {
        Alarm alarm = buildAlarm(10, 12, 1);
        alarm.setAlarmType(AlarmType.RECURRING);
        PlaybackConfig config = PlaybackConfig.builder()
                .wakeServiceType("CLASSIC_FM")
                .wakeStreamId("classicfm")
                .sonosDeviceIds(List.of("p1"))
                .build();

        JobExecutionContext ctx = mockContext(ALARM_ID);
        when(alarmRepository.findById(ALARM_ID)).thenReturn(Optional.of(alarm));
        when(configRepository.findByUserId(USER_ID)).thenReturn(Optional.of(config));
        when(schedulerService.isActive(ALARM_ID)).thenReturn(true);

        job.executeInternal(ctx);

        verify(sseEmitterService).sendToUser(eq(USER_ID), eq("wake:started"),
                eq(Map.of("alarmId", ALARM_ID, "startVolume", 10, "targetVolume", 12, "rampMinutes", 1)));
        verify(sseEmitterService).sendToUser(eq(USER_ID), eq("wake:stopped"),
                eq(Map.of("alarmId", ALARM_ID, "reason", "complete")));
    }

    // -- startPlaybackForAlarm --

    @Test
    void startPlaybackForAlarm_usesSonosForClassicFm() {
        Alarm alarm = buildAlarm(10, 60, 30);
        PlaybackConfig config = PlaybackConfig.builder()
                .wakeServiceType("CLASSIC_FM")
                .wakeStreamId("classicfm-calm")
                .sonosDeviceIds(List.of("player-1", "player-2"))
                .build();

        job.startPlaybackForAlarm(alarm, config);

        verify(sonosPlaybackService).startPlayback(
                eq(new PlaybackSource.Stream("http://media-ice.musicradio.com/ClassicFMCalmMP3")),
                eq(List.of("player-1", "player-2")), eq(config));
        verify(sonosPlaybackService).setVolume(eq(List.of("player-1", "player-2")), eq(10), eq(config));
    }

    @Test
    void startPlaybackForAlarm_usesSpotifyForSpotifyType() {
        Alarm alarm = buildAlarm(15, 50, 20);
        PlaybackConfig config = PlaybackConfig.builder()
                .wakeServiceType("SPOTIFY")
                .wakePlaylistId("playlist-123")
                .spotifyDeviceId("echo-1")
                .build();

        job.startPlaybackForAlarm(alarm, config);

        verify(spotifyPlaybackService).startPlayback(
                eq(new PlaybackSource.Playlist("playlist-123")),
                eq(List.of("echo-1")), eq(config));
        verify(spotifyPlaybackService).setVolume(eq(List.of("echo-1")), eq(15), eq(config));
    }

    // -- rampVolume --

    @Test
    void rampVolume_skipsWhenRampDurationZero() {
        Alarm alarm = buildAlarm(10, 60, 0);
        PlaybackConfig config = PlaybackConfig.builder()
                .wakeServiceType("CLASSIC_FM")
                .sonosDeviceIds(List.of("player-1"))
                .build();

        job.rampVolume(alarm, config, USER_ID);

        verify(sonosPlaybackService, never()).setVolume(anyList(), anyInt(), any());
    }

    @Test
    void rampVolume_skipsWhenStartAboveTarget() {
        Alarm alarm = buildAlarm(60, 10, 30);
        PlaybackConfig config = PlaybackConfig.builder()
                .wakeServiceType("CLASSIC_FM")
                .sonosDeviceIds(List.of("player-1"))
                .build();

        job.rampVolume(alarm, config, USER_ID);

        verify(sonosPlaybackService, never()).setVolume(anyList(), anyInt(), any());
    }

    @Test
    void rampVolume_incrementsVolumeToTarget() {
        Alarm alarm = buildAlarm(10, 13, 3);
        PlaybackConfig config = PlaybackConfig.builder()
                .wakeServiceType("CLASSIC_FM")
                .sonosDeviceIds(List.of("player-1"))
                .build();

        when(schedulerService.isActive(ALARM_ID)).thenReturn(true);

        job.rampVolume(alarm, config, USER_ID);

        // volumeRange (3) == rampMinutes (3): 3 even steps of 1, final step forced to target
        verify(sonosPlaybackService).setVolume(eq(List.of("player-1")), eq(11), eq(config));
        verify(sonosPlaybackService).setVolume(eq(List.of("player-1")), eq(12), eq(config));
        verify(sonosPlaybackService).setVolume(eq(List.of("player-1")), eq(13), eq(config));
        verify(sonosPlaybackService, times(3)).setVolume(any(), anyInt(), any());
    }

    @Test
    void rampVolume_oneMinuteRampSetsVolumeOnceAtTarget() {
        // volumeRange (50) > rampMinutes (1): steps is capped at rampMinutes, so
        // there is exactly one step and the forced final-step branch lands on target.
        Alarm alarm = buildAlarm(10, 60, 1);
        PlaybackConfig config = PlaybackConfig.builder()
                .wakeServiceType("CLASSIC_FM")
                .sonosDeviceIds(List.of("player-1"))
                .build();

        when(schedulerService.isActive(ALARM_ID)).thenReturn(true);

        job.rampVolume(alarm, config, USER_ID);

        verify(sonosPlaybackService, times(1)).setVolume(eq(List.of("player-1")), eq(60), eq(config));
    }

    @Test
    void rampVolume_spreadsTheRemainderInsteadOfDumpingItOnTheFinalStep() {
        // 10% -> 60% over 30 minutes: volumeRange (50) exceeds rampMinutes (30), so steps is
        // capped at 30 and the per-step increment does not divide evenly.
        //
        // Regression test for a fixed defect. The old arithmetic floored the increment to 1
        // and forced the last step to target, so the ramp crept to 39% by minute 29 and then
        // jumped 21 points in a single command.
        Alarm alarm = buildAlarm(10, 60, 30);
        PlaybackConfig config = PlaybackConfig.builder()
                .wakeServiceType("CLASSIC_FM")
                .sonosDeviceIds(List.of("player-1"))
                .build();

        when(schedulerService.isActive(ALARM_ID)).thenReturn(true);

        job.rampVolume(alarm, config, USER_ID);

        ArgumentCaptor<Integer> volumes = ArgumentCaptor.forClass(Integer.class);
        verify(sonosPlaybackService, times(30))
                .setVolume(eq(List.of("player-1")), volumes.capture(), eq(config));
        List<Integer> seen = volumes.getAllValues();

        assertThat(seen).hasSize(30);
        assertThat(seen.get(seen.size() - 1))
                .as("must still finish exactly on target")
                .isEqualTo(60);
        assertThat(seen).isSorted();

        // The actual fix: no single jump carries the slack. With a range of 50 over 30 steps
        // the average is 1.67, so steps of 1 and 2 are expected and anything larger is the
        // old bug returning.
        int previous = 10;
        for (int volume : seen) {
            assertThat(volume - previous)
                    .as("step from %d%% to %d%% is a jolt, not a ramp", previous, volume)
                    .isBetween(1, 2);
            previous = volume;
        }
    }

    @Test
    void volumeAtStep_landsExactlyOnTargetForAwkwardRanges() {
        // Property check across ratios that do not divide evenly, including range < steps.
        int[][] cases = {{10, 60, 30}, {0, 100, 7}, {5, 6, 1}, {20, 41, 13}, {1, 99, 98}};
        for (int[] c : cases) {
            int start = c[0];
            int target = c[1];
            int steps = c[2];
            int range = target - start;
            assertThat(AlarmJob.volumeAtStep(start, range, steps, steps))
                    .as("%d%%->%d%% over %d steps must end on target", start, target, steps)
                    .isEqualTo(target);
            assertThat(AlarmJob.volumeAtStep(start, range, steps, 1))
                    .as("first step must move, and must not overshoot")
                    .isBetween(start, target);
        }
    }

    @Test
    void rampVolume_abortsWhenAlarmStopped() {
        Alarm alarm = buildAlarm(10, 60, 30);
        PlaybackConfig config = PlaybackConfig.builder()
                .wakeServiceType("CLASSIC_FM")
                .sonosDeviceIds(List.of("player-1"))
                .build();

        // Alarm is not active — ramp should abort after first sleep
        when(schedulerService.isActive(ALARM_ID)).thenReturn(false);

        job.rampVolume(alarm, config, USER_ID);

        // Should not set volume because isActive returns false
        verify(sonosPlaybackService, never()).setVolume(anyList(), anyInt(), any());
    }

    @Test
    void rampVolume_emitsProgressEvents() {
        Alarm alarm = buildAlarm(10, 13, 3);
        PlaybackConfig config = PlaybackConfig.builder()
                .wakeServiceType("CLASSIC_FM")
                .sonosDeviceIds(List.of("player-1"))
                .build();

        when(schedulerService.isActive(ALARM_ID)).thenReturn(true);

        job.rampVolume(alarm, config, USER_ID);

        verify(sseEmitterService).sendToUser(eq(USER_ID), eq("wake:progress"),
                eq(Map.of("alarmId", ALARM_ID, "volume", 11, "step", 1, "totalSteps", 3)));
        verify(sseEmitterService).sendToUser(eq(USER_ID), eq("wake:progress"),
                eq(Map.of("alarmId", ALARM_ID, "volume", 12, "step", 2, "totalSteps", 3)));
        verify(sseEmitterService).sendToUser(eq(USER_ID), eq("wake:progress"),
                eq(Map.of("alarmId", ALARM_ID, "volume", 13, "step", 3, "totalSteps", 3)));

        verify(schedulerService).updateWakeState(
                eq(ALARM_ID), eq(new WakeRampState(ALARM_ID, USER_ID, 11, 13, 1, 3, 3)));
        verify(schedulerService).updateWakeState(
                eq(ALARM_ID), eq(new WakeRampState(ALARM_ID, USER_ID, 12, 13, 2, 3, 3)));
        verify(schedulerService).updateWakeState(
                eq(ALARM_ID), eq(new WakeRampState(ALARM_ID, USER_ID, 13, 13, 3, 3, 3)));
    }

    // -- resolvePlaybackService --

    @Test
    void resolvePlaybackService_returnsSonosForClassicFm() {
        PlaybackService result = job.resolvePlaybackService("CLASSIC_FM");
        assertThat(result).isSameAs(sonosPlaybackService);
    }

    @Test
    void resolvePlaybackService_returnsSpotifyForSpotify() {
        PlaybackService result = job.resolvePlaybackService("SPOTIFY");
        assertThat(result).isSameAs(spotifyPlaybackService);
    }

    @Test
    void resolvePlaybackService_defaultsToSonos() {
        PlaybackService result = job.resolvePlaybackService(null);
        assertThat(result).isSameAs(sonosPlaybackService);
    }

    // -- resolveSource --

    @Test
    void resolveSource_returnsStreamForClassicFm() {
        PlaybackConfig config = PlaybackConfig.builder()
                .wakeServiceType("CLASSIC_FM")
                .wakeStreamId("classicfm-calm")
                .build();

        PlaybackSource source = job.resolveSource(config);

        assertThat(source).isEqualTo(new PlaybackSource.Stream("http://media-ice.musicradio.com/ClassicFMCalmMP3"));
    }

    @Test
    void resolveSource_returnsPlaylistForSpotify() {
        PlaybackConfig config = PlaybackConfig.builder()
                .wakeServiceType("SPOTIFY")
                .wakePlaylistId("playlist-123")
                .build();

        PlaybackSource source = job.resolveSource(config);

        assertThat(source).isEqualTo(new PlaybackSource.Playlist("playlist-123"));
    }

    // -- resolveDeviceIds --

    @Test
    void resolveDeviceIds_returnsSonosDevices() {
        PlaybackConfig config = PlaybackConfig.builder()
                .wakeServiceType("CLASSIC_FM")
                .sonosDeviceIds(List.of("p1", "p2"))
                .build();

        assertThat(job.resolveDeviceIds(config)).containsExactly("p1", "p2");
    }

    @Test
    void resolveDeviceIds_returnsSpotifyDevice() {
        PlaybackConfig config = PlaybackConfig.builder()
                .wakeServiceType("SPOTIFY")
                .spotifyDeviceId("echo-1")
                .build();

        assertThat(job.resolveDeviceIds(config)).containsExactly("echo-1");
    }

    @Test
    void resolveDeviceIds_returnsEmptyWhenSonosNull() {
        PlaybackConfig config = PlaybackConfig.builder()
                .wakeServiceType("CLASSIC_FM")
                .build();

        assertThat(job.resolveDeviceIds(config)).isEmpty();
    }

    @Test
    void resolveDeviceIds_returnsEmptyWhenSpotifyNull() {
        PlaybackConfig config = PlaybackConfig.builder()
                .wakeServiceType("SPOTIFY")
                .build();

        assertThat(job.resolveDeviceIds(config)).isEmpty();
    }


    // -- Ramp bounds --

    @Test
    void executeInternal_skipsRampWhenDurationIsZero() throws Exception {
        Alarm alarm = buildAlarm(10, 60, 0);
        PlaybackConfig config = sonosConfig();
        JobExecutionContext ctx = mockContext(ALARM_ID);
        when(alarmRepository.findById(ALARM_ID)).thenReturn(Optional.of(alarm));
        when(configRepository.findByUserId(USER_ID)).thenReturn(Optional.of(config));

        job.executeInternal(ctx);

        // Playback starts at the start volume and stays there — no ramp steps
        verify(sonosPlaybackService).setVolume(eq(List.of("p1")), eq(10), eq(config));
        verify(sonosPlaybackService, times(1)).setVolume(any(), anyInt(), any());
    }

    @Test
    void executeInternal_skipsRampWhenTargetIsNotAboveStart() throws Exception {
        Alarm alarm = buildAlarm(60, 60, 30);
        PlaybackConfig config = sonosConfig();
        JobExecutionContext ctx = mockContext(ALARM_ID);
        when(alarmRepository.findById(ALARM_ID)).thenReturn(Optional.of(alarm));
        when(configRepository.findByUserId(USER_ID)).thenReturn(Optional.of(config));

        job.executeInternal(ctx);

        verify(sonosPlaybackService).setVolume(eq(List.of("p1")), eq(60), eq(config));
        verify(sonosPlaybackService, times(1)).setVolume(any(), anyInt(), any());
    }

    // -- Hue --

    @Test
    void executeInternal_bringsHueLightsUpWithTheVolume() throws Exception {
        Alarm alarm = buildAlarm(10, 12, 1);
        PlaybackConfig config = sonosConfig();
        config.setHueEnabled(true);
        config.setHueRoomIds(List.of("gl-1"));
        JobExecutionContext ctx = mockContext(ALARM_ID);
        when(alarmRepository.findById(ALARM_ID)).thenReturn(Optional.of(alarm));
        when(configRepository.findByUserId(USER_ID)).thenReturn(Optional.of(config));
        when(schedulerService.isActive(ALARM_ID)).thenReturn(true);

        job.executeInternal(ctx);

        verify(hueService).setOn(List.of("gl-1"), true, config);
        // start volume (10), then the single forced final ramp step (12)
        verify(hueService).setBrightness(eq(List.of("gl-1")), eq(10), eq(config));
        verify(hueService).setBrightness(eq(List.of("gl-1")), eq(12), eq(config));
    }

    @Test
    void executeInternal_wakeContinuesWhenHueFails() throws Exception {
        // A dead bridge must never cost someone their alarm
        PlaybackConfig config = sonosConfigWithHue();
        doThrow(new RuntimeException("bridge unreachable"))
                .when(hueService).setOn(List.of("gl-1"), true, config);
        doThrow(new RuntimeException("bridge unreachable"))
                .when(hueService).setBrightness(eq(List.of("gl-1")), anyInt(), eq(config));
        Alarm alarm = buildAlarm(10, 12, 1);
        JobExecutionContext ctx = mockContext(ALARM_ID);
        when(alarmRepository.findById(ALARM_ID)).thenReturn(Optional.of(alarm));
        when(configRepository.findByUserId(USER_ID)).thenReturn(Optional.of(config));
        when(schedulerService.isActive(ALARM_ID)).thenReturn(true);

        job.executeInternal(ctx);

        verify(sonosPlaybackService).startPlayback(
                eq(new PlaybackSource.Stream("http://media-ice.musicradio.com/ClassicFMMP3")),
                eq(List.of("p1")), eq(config));
        verify(sonosPlaybackService).setVolume(eq(List.of("p1")), eq(10), eq(config));
        verify(sonosPlaybackService).setVolume(eq(List.of("p1")), eq(12), eq(config));
    }

    @Test
    void executeInternal_aFailedHueSetOnDoesNotSkipTheStartBrightnessOrTheRamp() throws Exception {
        // HueService now throws when a command fails (so its circuit breaker can see it). The
        // wake start used to issue setOn and setBrightness under one guard, so a failed setOn
        // would have silently dropped the brightness command that follows it.
        PlaybackConfig config = sonosConfigWithHue();
        doThrow(new HueCommandException("setOn", List.of("gl-1")))
                .when(hueService).setOn(List.of("gl-1"), true, config);
        Alarm alarm = buildAlarm(10, 12, 1);
        JobExecutionContext ctx = mockContext(ALARM_ID);
        when(alarmRepository.findById(ALARM_ID)).thenReturn(Optional.of(alarm));
        when(configRepository.findByUserId(USER_ID)).thenReturn(Optional.of(config));
        when(schedulerService.isActive(ALARM_ID)).thenReturn(true);

        assertThatNoException().isThrownBy(() -> job.executeInternal(ctx));

        verify(hueService).setBrightness(eq(List.of("gl-1")), eq(10), eq(config));
        verify(sonosPlaybackService).setVolume(eq(List.of("p1")), eq(12), eq(config));
    }

    private PlaybackConfig sonosConfigWithHue() {
        PlaybackConfig config = sonosConfig();
        config.setHueEnabled(true);
        config.setHueRoomIds(List.of("gl-1"));
        return config;
    }

    @Test
    void executeInternal_skipsHueWhenNoRoomsSelected() throws Exception {
        Alarm alarm = buildAlarm(10, 12, 1);
        PlaybackConfig config = sonosConfig();
        config.setHueEnabled(true);
        config.setHueRoomIds(List.of());
        JobExecutionContext ctx = mockContext(ALARM_ID);
        when(alarmRepository.findById(ALARM_ID)).thenReturn(Optional.of(alarm));
        when(configRepository.findByUserId(USER_ID)).thenReturn(Optional.of(config));
        when(schedulerService.isActive(ALARM_ID)).thenReturn(true);

        job.executeInternal(ctx);

        verifyNoInteractions(hueService);
    }

    @Test
    void executeInternal_skipsHueWhenRoomsAreNull() throws Exception {
        Alarm alarm = buildAlarm(10, 12, 1);
        PlaybackConfig config = sonosConfig();
        config.setHueEnabled(true);
        config.setHueRoomIds(null);
        JobExecutionContext ctx = mockContext(ALARM_ID);
        when(alarmRepository.findById(ALARM_ID)).thenReturn(Optional.of(alarm));
        when(configRepository.findByUserId(USER_ID)).thenReturn(Optional.of(config));
        when(schedulerService.isActive(ALARM_ID)).thenReturn(true);

        job.executeInternal(ctx);

        verifyNoInteractions(hueService);
    }

    // -- Source logging --

    @Test
    void executeInternal_firesSpotifyPlaylistAlarm() throws Exception {
        Alarm alarm = buildAlarm(10, 12, 1);
        PlaybackConfig config = PlaybackConfig.builder()
                .wakeServiceType("SPOTIFY")
                .wakePlaylistId("playlist-1")
                .spotifyDeviceId("echo-1")
                .build();
        JobExecutionContext ctx = mockContext(ALARM_ID);
        when(alarmRepository.findById(ALARM_ID)).thenReturn(Optional.of(alarm));
        when(configRepository.findByUserId(USER_ID)).thenReturn(Optional.of(config));
        when(schedulerService.isActive(ALARM_ID)).thenReturn(true);

        job.executeInternal(ctx);

        verify(spotifyPlaybackService).startPlayback(
                eq(new PlaybackSource.Playlist("playlist-1")), eq(List.of("echo-1")), eq(config));
    }

    private PlaybackConfig sonosConfig() {
        return PlaybackConfig.builder()
                .wakeServiceType("CLASSIC_FM")
                .wakeStreamId("classicfm")
                .sonosDeviceIds(List.of("p1"))
                .build();
    }

    // -- Helpers --

    private JobExecutionContext mockContext(long alarmId) {
        JobExecutionContext ctx = mock(JobExecutionContext.class);
        JobDataMap dataMap = new JobDataMap();
        dataMap.put(AlarmJob.ALARM_ID_KEY, alarmId);
        when(ctx.getMergedJobDataMap()).thenReturn(dataMap);
        return ctx;
    }

    private Alarm buildAlarm(int startVol, int targetVol, int rampMinutes) {
        return Alarm.builder()
                .id(ALARM_ID)
                .user(User.builder().id(USER_ID).build())
                .alarmType(AlarmType.RECURRING)
                .wakeTime(LocalTime.of(7, 0))
                .startVolume(startVol)
                .targetVolume(targetVol)
                .rampDurationMinutes(rampMinutes)
                .enabled(true)
                .build();
    }
}
