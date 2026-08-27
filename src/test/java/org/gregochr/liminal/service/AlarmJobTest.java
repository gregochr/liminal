package org.gregochr.liminal.service;

import org.gregochr.liminal.model.*;
import org.gregochr.liminal.repository.AlarmRepository;
import org.gregochr.liminal.repository.PlaybackConfigRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.quartz.JobDataMap;
import org.quartz.JobExecutionContext;

import java.time.LocalTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AlarmJobTest {

    @Mock private AlarmRepository alarmRepository;
    @Mock private PlaybackConfigRepository configRepository;
    @Mock private SonosPlaybackService sonosPlaybackService;
    @Mock private SpotifyPlaybackService spotifyPlaybackService;
    @Mock private SchedulerService schedulerService;
    @Mock private SseEmitterService sseEmitterService;

    private AlarmJob job;

    @BeforeEach
    void setUp() {
        job = new AlarmJob() {
            @Override
            void sleep(long millis) {
                // no-op in tests
            }
        };
        job.setAlarmRepository(alarmRepository);
        job.setConfigRepository(configRepository);
        job.setSonosPlaybackService(sonosPlaybackService);
        job.setSpotifyPlaybackService(spotifyPlaybackService);
        job.setSchedulerService(schedulerService);
        job.setSseEmitterService(sseEmitterService);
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

        JobExecutionContext ctx = mockContext(1L);
        when(alarmRepository.findById(1L)).thenReturn(Optional.of(alarm));
        when(configRepository.findByUserId(1L)).thenReturn(Optional.of(config));
        when(schedulerService.isActive(1L)).thenReturn(true);

        job.executeInternal(ctx);

        verify(schedulerService).markActive(eq(1L), any(WakeRampState.class));
        verify(sonosPlaybackService).startPlayback(any(), any(), any());
        verify(schedulerService).clearActive(1L);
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

        JobExecutionContext ctx = mockContext(1L);
        when(alarmRepository.findById(1L)).thenReturn(Optional.of(alarm));

        job.executeInternal(ctx);

        verify(schedulerService, never()).markActive(anyLong(), any());
    }

    @Test
    void executeInternal_skipsWhenNoConfig() throws Exception {
        Alarm alarm = buildAlarm(10, 60, 30);

        JobExecutionContext ctx = mockContext(1L);
        when(alarmRepository.findById(1L)).thenReturn(Optional.of(alarm));
        when(configRepository.findByUserId(1L)).thenReturn(Optional.empty());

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

        JobExecutionContext ctx = mockContext(1L);
        when(alarmRepository.findById(1L)).thenReturn(Optional.of(alarm));
        when(configRepository.findByUserId(1L)).thenReturn(Optional.of(config));
        when(schedulerService.isActive(1L)).thenReturn(true);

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

        JobExecutionContext ctx = mockContext(1L);
        when(alarmRepository.findById(1L)).thenReturn(Optional.of(alarm));
        when(configRepository.findByUserId(1L)).thenReturn(Optional.of(config));
        doThrow(new RuntimeException("API error")).when(sonosPlaybackService).startPlayback(any(), any(), any());

        job.executeInternal(ctx);

        verify(schedulerService).clearActive(1L);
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

        JobExecutionContext ctx = mockContext(1L);
        when(alarmRepository.findById(1L)).thenReturn(Optional.of(alarm));
        when(configRepository.findByUserId(1L)).thenReturn(Optional.of(config));
        when(schedulerService.isActive(1L)).thenReturn(true);

        job.executeInternal(ctx);

        verify(sseEmitterService).sendToUser(eq(1L), eq("wake:started"), any());
        verify(sseEmitterService).sendToUser(eq(1L), eq("wake:stopped"), any());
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
                eq(List.of("player-1", "player-2")), any());
        verify(sonosPlaybackService).setVolume(eq(List.of("player-1", "player-2")), eq(10), any());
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
                eq(List.of("echo-1")), any());
        verify(spotifyPlaybackService).setVolume(eq(List.of("echo-1")), eq(15), any());
    }

    // -- rampVolume --

    @Test
    void rampVolume_skipsWhenRampDurationZero() {
        Alarm alarm = buildAlarm(10, 60, 0);
        PlaybackConfig config = PlaybackConfig.builder()
                .wakeServiceType("CLASSIC_FM")
                .sonosDeviceIds(List.of("player-1"))
                .build();

        job.rampVolume(alarm, config, 1L);

        verify(sonosPlaybackService, never()).setVolume(anyList(), anyInt(), any());
    }

    @Test
    void rampVolume_skipsWhenStartAboveTarget() {
        Alarm alarm = buildAlarm(60, 10, 30);
        PlaybackConfig config = PlaybackConfig.builder()
                .wakeServiceType("CLASSIC_FM")
                .sonosDeviceIds(List.of("player-1"))
                .build();

        job.rampVolume(alarm, config, 1L);

        verify(sonosPlaybackService, never()).setVolume(anyList(), anyInt(), any());
    }

    @Test
    void rampVolume_incrementsVolumeToTarget() {
        Alarm alarm = buildAlarm(10, 13, 3);
        PlaybackConfig config = PlaybackConfig.builder()
                .wakeServiceType("CLASSIC_FM")
                .sonosDeviceIds(List.of("player-1"))
                .build();

        when(schedulerService.isActive(1L)).thenReturn(true);

        job.rampVolume(alarm, config, 1L);

        // 3 steps: 11, 12, 13 (final step always hits target)
        verify(sonosPlaybackService, times(3)).setVolume(eq(List.of("player-1")), anyInt(), any());
        verify(sonosPlaybackService).setVolume(eq(List.of("player-1")), eq(13), any()); // final target
    }

    @Test
    void rampVolume_abortsWhenAlarmStopped() {
        Alarm alarm = buildAlarm(10, 60, 30);
        PlaybackConfig config = PlaybackConfig.builder()
                .wakeServiceType("CLASSIC_FM")
                .sonosDeviceIds(List.of("player-1"))
                .build();

        // Alarm is not active — ramp should abort after first sleep
        when(schedulerService.isActive(1L)).thenReturn(false);

        job.rampVolume(alarm, config, 1L);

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

        when(schedulerService.isActive(1L)).thenReturn(true);

        job.rampVolume(alarm, config, 1L);

        verify(sseEmitterService, times(3)).sendToUser(eq(1L), eq("wake:progress"), any());
        verify(schedulerService, times(3)).updateWakeState(eq(1L), any(WakeRampState.class));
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
        JobExecutionContext ctx = mockContext(1L);
        when(alarmRepository.findById(1L)).thenReturn(Optional.of(alarm));
        when(configRepository.findByUserId(1L)).thenReturn(Optional.of(config));

        job.executeInternal(ctx);

        // Playback starts at the start volume and stays there — no ramp steps
        verify(sonosPlaybackService).setVolume(any(), eq(10), any());
        verify(sonosPlaybackService, times(1)).setVolume(any(), anyInt(), any());
    }

    @Test
    void executeInternal_skipsRampWhenTargetIsNotAboveStart() throws Exception {
        Alarm alarm = buildAlarm(60, 60, 30);
        PlaybackConfig config = sonosConfig();
        JobExecutionContext ctx = mockContext(1L);
        when(alarmRepository.findById(1L)).thenReturn(Optional.of(alarm));
        when(configRepository.findByUserId(1L)).thenReturn(Optional.of(config));

        job.executeInternal(ctx);

        verify(sonosPlaybackService, times(1)).setVolume(any(), anyInt(), any());
    }

    // -- Hue --

    @Test
    void executeInternal_bringsHueLightsUpWithTheVolume() throws Exception {
        HueService hueService = mock(HueService.class);
        job.setHueService(hueService);
        Alarm alarm = buildAlarm(10, 12, 1);
        PlaybackConfig config = sonosConfig();
        config.setHueEnabled(true);
        config.setHueRoomIds(List.of("gl-1"));
        JobExecutionContext ctx = mockContext(1L);
        when(alarmRepository.findById(1L)).thenReturn(Optional.of(alarm));
        when(configRepository.findByUserId(1L)).thenReturn(Optional.of(config));
        when(schedulerService.isActive(1L)).thenReturn(true);

        job.executeInternal(ctx);

        verify(hueService).setOn(List.of("gl-1"), true, config);
        verify(hueService, atLeastOnce()).setBrightness(eq(List.of("gl-1")), anyInt(), eq(config));
    }

    @Test
    void executeInternal_wakeContinuesWhenHueFails() throws Exception {
        // A dead bridge must never cost someone their alarm
        HueService hueService = mock(HueService.class);
        job.setHueService(hueService);
        doThrow(new RuntimeException("bridge unreachable"))
                .when(hueService).setOn(any(), anyBoolean(), any());
        doThrow(new RuntimeException("bridge unreachable"))
                .when(hueService).setBrightness(any(), anyInt(), any());
        Alarm alarm = buildAlarm(10, 12, 1);
        PlaybackConfig config = sonosConfig();
        config.setHueEnabled(true);
        config.setHueRoomIds(List.of("gl-1"));
        JobExecutionContext ctx = mockContext(1L);
        when(alarmRepository.findById(1L)).thenReturn(Optional.of(alarm));
        when(configRepository.findByUserId(1L)).thenReturn(Optional.of(config));
        when(schedulerService.isActive(1L)).thenReturn(true);

        job.executeInternal(ctx);

        verify(sonosPlaybackService).startPlayback(any(), any(), any());
        verify(sonosPlaybackService, atLeast(2)).setVolume(any(), anyInt(), any());
    }

    @Test
    void executeInternal_skipsHueWhenNoRoomsSelected() throws Exception {
        HueService hueService = mock(HueService.class);
        job.setHueService(hueService);
        Alarm alarm = buildAlarm(10, 12, 1);
        PlaybackConfig config = sonosConfig();
        config.setHueEnabled(true);
        config.setHueRoomIds(List.of());
        JobExecutionContext ctx = mockContext(1L);
        when(alarmRepository.findById(1L)).thenReturn(Optional.of(alarm));
        when(configRepository.findByUserId(1L)).thenReturn(Optional.of(config));
        when(schedulerService.isActive(1L)).thenReturn(true);

        job.executeInternal(ctx);

        verifyNoInteractions(hueService);
    }

    @Test
    void executeInternal_skipsHueWhenRoomsAreNull() throws Exception {
        HueService hueService = mock(HueService.class);
        job.setHueService(hueService);
        Alarm alarm = buildAlarm(10, 12, 1);
        PlaybackConfig config = sonosConfig();
        config.setHueEnabled(true);
        config.setHueRoomIds(null);
        JobExecutionContext ctx = mockContext(1L);
        when(alarmRepository.findById(1L)).thenReturn(Optional.of(alarm));
        when(configRepository.findByUserId(1L)).thenReturn(Optional.of(config));
        when(schedulerService.isActive(1L)).thenReturn(true);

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
        JobExecutionContext ctx = mockContext(1L);
        when(alarmRepository.findById(1L)).thenReturn(Optional.of(alarm));
        when(configRepository.findByUserId(1L)).thenReturn(Optional.of(config));
        when(schedulerService.isActive(1L)).thenReturn(true);

        job.executeInternal(ctx);

        verify(spotifyPlaybackService).startPlayback(
                eq(new PlaybackSource.Playlist("playlist-1")), eq(List.of("echo-1")), any());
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
                .id(1L)
                .user(User.builder().id(1L).build())
                .alarmType(AlarmType.RECURRING)
                .wakeTime(LocalTime.of(7, 0))
                .startVolume(startVol)
                .targetVolume(targetVol)
                .rampDurationMinutes(rampMinutes)
                .enabled(true)
                .build();
    }
}
