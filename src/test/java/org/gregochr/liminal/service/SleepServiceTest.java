package org.gregochr.liminal.service;

import org.gregochr.liminal.model.PlaybackConfig;
import org.gregochr.liminal.model.User;
import org.gregochr.liminal.repository.PlaybackConfigRepository;
import org.gregochr.liminal.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SleepServiceTest {

    @Mock private PlaybackConfigRepository configRepository;
    @Mock private UserRepository userRepository;
    @Mock private SonosPlaybackService sonosPlaybackService;
    @Mock private SpotifyPlaybackService spotifyPlaybackService;
    @Mock private SseEmitterService sseEmitterService;
    @Mock private SonosEventService sonosEventService;
    @Mock private SonosSubscriptionService sonosSubscriptionService;
    @Mock private NotificationService notificationService;

    private SleepService service;

    @BeforeEach
    void setUp() {
        service = new SleepService(configRepository, userRepository, sonosPlaybackService, spotifyPlaybackService,
                sseEmitterService, sonosEventService, sonosSubscriptionService, notificationService) {
            @Override
            void sleep(long millis) {
                // no-op in tests
            }
        };
    }

    // -- runSleepRamp --

    @Test
    void runSleepRamp_startsPlaybackAndRampsDownFromCurrentVolume() {
        PlaybackConfig config = buildSleepConfig("CLASSIC_FM", "classicfm-calm", null);
        config.setSleepRampMinutes(5);

        when(sonosPlaybackService.getVolume(List.of("player-1", "player-2"))).thenReturn(30);

        service.markActive(1L);
        service.runSleepRamp(1L, "testuser", config);

        verify(sonosPlaybackService).startPlayback(
                eq(new PlaybackSource.Stream("http://media-ice.musicradio.com/ClassicFMCalmMP3")),
                eq(List.of("player-1", "player-2")));

        // Should NOT force volume to 40 — reads current volume instead
        verify(sonosPlaybackService, never()).setVolume(any(), eq(40));

        // Final step should set volume to 0
        verify(sonosPlaybackService).setVolume(List.of("player-1", "player-2"), 0);

        // Should pause at the end
        verify(sonosPlaybackService).pause(List.of("player-1", "player-2"));
    }

    @Test
    void runSleepRamp_skipsStartPlaybackWhenAlreadyPlaying() {
        PlaybackConfig config = buildSleepConfig("CLASSIC_FM", "classicfm-calm", null);
        config.setSleepRampMinutes(5);

        when(sonosPlaybackService.isPlaying(List.of("player-1", "player-2"))).thenReturn(true);
        when(sonosPlaybackService.getVolume(List.of("player-1", "player-2"))).thenReturn(20);

        service.markActive(1L);
        service.runSleepRamp(1L, "testuser", config);

        // Should NOT call startPlayback — already playing
        verify(sonosPlaybackService, never()).startPlayback(any(), any());

        // Should still ramp and pause
        verify(sonosPlaybackService).setVolume(List.of("player-1", "player-2"), 0);
        verify(sonosPlaybackService).pause(List.of("player-1", "player-2"));
    }

    @Test
    void runSleepRamp_usesDefaultVolumeWhenGetVolumeReturnsZero() {
        PlaybackConfig config = buildSleepConfig("CLASSIC_FM", "classicfm-calm", null);
        config.setSleepRampMinutes(5);

        when(sonosPlaybackService.getVolume(any())).thenReturn(0);

        service.markActive(1L);
        service.runSleepRamp(1L, "testuser", config);

        // Should fall back to DEFAULT_START_VOLUME (40) for ramp calculation
        verify(sonosPlaybackService).startPlayback(any(), any());
        verify(sonosPlaybackService).pause(any());
    }

    @Test
    void runSleepRamp_usesSpotifyWhenConfigured() {
        PlaybackConfig config = buildSleepConfig("SPOTIFY", null, "sleep-playlist-1");
        config.setSleepRampMinutes(5);

        when(spotifyPlaybackService.getVolume(List.of("echo-1"))).thenReturn(50);

        service.markActive(1L);
        service.runSleepRamp(1L, "testuser", config);

        verify(spotifyPlaybackService).startPlayback(
                eq(new PlaybackSource.Playlist("sleep-playlist-1")),
                eq(List.of("echo-1")));
        verify(spotifyPlaybackService).setVolume(List.of("echo-1"), 0);
        verify(spotifyPlaybackService).pause(List.of("echo-1"));
    }

    @Test
    void runSleepRamp_usesDefaultRampWhenNull() {
        PlaybackConfig config = buildSleepConfig("CLASSIC_FM", "classicfm", null);
        config.setSleepRampMinutes(null);

        when(sonosPlaybackService.getVolume(any())).thenReturn(30);

        service.markActive(1L);
        service.runSleepRamp(1L, "testuser", config);

        // Should still complete without error using default 25 min ramp
        verify(sonosPlaybackService).startPlayback(any(), any());
        verify(sonosPlaybackService).pause(List.of("player-1", "player-2"));
    }

    @Test
    void runSleepRamp_volumeNeverGoesNegative() {
        PlaybackConfig config = buildSleepConfig("CLASSIC_FM", "classicfm-calm", null);
        config.setSleepRampMinutes(100); // More minutes than volume steps

        when(sonosPlaybackService.getVolume(any())).thenReturn(30);

        service.markActive(1L);
        service.runSleepRamp(1L, "testuser", config);

        // Capture all setVolume calls
        ArgumentCaptor<Integer> volumeCaptor = ArgumentCaptor.forClass(Integer.class);
        verify(sonosPlaybackService, atLeastOnce()).setVolume(any(), volumeCaptor.capture());

        // No volume should be negative
        for (int vol : volumeCaptor.getAllValues()) {
            assertThat(vol).isGreaterThanOrEqualTo(0);
        }

        // Final call should be pause
        verify(sonosPlaybackService).pause(any());
    }

    @Test
    void runSleepRamp_abortsWhenSessionRemoved() {
        PlaybackConfig config = buildSleepConfig("CLASSIC_FM", "classicfm-calm", null);
        config.setSleepRampMinutes(30);

        when(sonosPlaybackService.getVolume(any())).thenReturn(30);

        // Mark active, then simulate user stopping mid-ramp
        service.markActive(1L);

        // Override sleep() to remove active session on first call — simulates user stop
        SleepService stoppingService = new SleepService(configRepository, userRepository,
                sonosPlaybackService, spotifyPlaybackService, sseEmitterService,
                sonosEventService, sonosSubscriptionService, notificationService) {
            private boolean first = true;
            @Override
            void sleep(long millis) {
                if (first) {
                    first = false;
                    this.stopSleep(1L);
                }
            }
        };
        stoppingService.markActive(1L);
        stoppingService.runSleepRamp(1L, "testuser", config);

        // Playback starts but ramp exits after session removed
        verify(sonosPlaybackService).startPlayback(any(), any());
        verify(sonosPlaybackService, never()).setVolume(any(), eq(0));
        verify(sonosPlaybackService, never()).pause(any());
    }

    @Test
    void runSleepRamp_handlesPlaybackException() {
        PlaybackConfig config = buildSleepConfig("CLASSIC_FM", "classicfm", null);
        config.setSleepRampMinutes(5);

        doThrow(new RuntimeException("API error")).when(sonosPlaybackService).startPlayback(any(), any());

        // Should not throw — error is logged
        assertThatCode(() -> service.runSleepRamp(1L, "testuser", config)).doesNotThrowAnyException();
    }

    @Test
    void runSleepRamp_emitsProgressEvents() {
        PlaybackConfig config = buildSleepConfig("CLASSIC_FM", "classicfm-calm", null);
        config.setSleepRampMinutes(5);

        when(sonosPlaybackService.getVolume(any())).thenReturn(30);

        service.markActive(1L);
        service.runSleepRamp(1L, "testuser", config);

        // Should emit sleep:progress for each step (including initial state)
        verify(sseEmitterService, atLeastOnce()).sendToUser(eq(1L), eq("sleep:progress"), any());
        // Should emit sleep:stopped when complete
        verify(sseEmitterService).sendToUser(eq(1L), eq("sleep:stopped"), any());
    }

    // -- Ramp resilience --

    @Test
    void runSleepRamp_continuesAfterStepFailure() {
        PlaybackConfig config = buildSleepConfig("CLASSIC_FM", "classicfm-calm", null);
        config.setSleepRampMinutes(5);

        when(sonosPlaybackService.getVolume(any())).thenReturn(10);

        // Fail the first setVolume call, succeed the rest
        doThrow(new RuntimeException("transient"))
                .doNothing()
                .when(sonosPlaybackService).setVolume(any(), anyInt());

        service.markActive(1L);
        service.runSleepRamp(1L, "testuser", config);

        // Ramp should complete — pause called at end
        verify(sonosPlaybackService).pause(any());
    }

    @Test
    void runSleepRamp_retriesWithinBudget() {
        PlaybackConfig config = buildSleepConfig("CLASSIC_FM", "classicfm-calm", null);
        config.setSleepRampMinutes(5);

        when(sonosPlaybackService.getVolume(any())).thenReturn(4); // 2 steps

        // Fail first attempt, succeed second
        doThrow(new RuntimeException("fail"))
                .doNothing()
                .when(sonosPlaybackService).setVolume(any(), eq(2));

        service.markActive(1L);
        service.runSleepRamp(1L, "testuser", config);

        // Should have retried and succeeded
        verify(sonosPlaybackService, atLeast(2)).setVolume(any(), eq(2));
        verify(sonosPlaybackService).pause(any());
    }

    @Test
    void runSleepRamp_sendsNotificationAfter5ConsecutiveFailures() {
        PlaybackConfig config = buildSleepConfig("CLASSIC_FM", "classicfm-calm", null);
        config.setSleepRampMinutes(5);

        when(sonosPlaybackService.getVolume(any())).thenReturn(20); // 10 steps

        // Fail all setVolume calls
        doThrow(new RuntimeException("always fail")).when(sonosPlaybackService).setVolume(any(), anyInt());

        service.markActive(1L);
        service.runSleepRamp(1L, "testuser", config);

        // Should send push notification after 5 consecutive failures
        verify(notificationService).sendToUser(eq(1L), eq("Sleep Ramp Struggling"), anyString());

        // Should send ramp:struggling SSE event
        verify(sseEmitterService).sendToUser(eq(1L), eq("ramp:struggling"), any());

        // Ramp should still complete (not abort)
        verify(sonosPlaybackService).pause(any());
    }

    @Test
    void executeWithBoundedRetry_budgetNeverExceedsInterval() {
        long intervalMs = 5000; // 5 seconds

        // Always fail
        Runnable alwaysFails = () -> { throw new RuntimeException("fail"); };

        long start = System.currentTimeMillis();
        boolean result = service.executeWithBoundedRetry(alwaysFails, intervalMs, "test", 10, 8, 1, 5);
        long elapsed = System.currentTimeMillis() - start;

        assertThat(result).isFalse();
        // Budget is 75% of 5000 = 3750ms. With no-op sleep, elapsed should be well under.
        assertThat(elapsed).isLessThan((long) (intervalMs * 0.75) + 500); // 500ms tolerance
    }

    // -- startSleep --

    @Test
    void startSleep_throwsWhenAlreadyActive() {
        service.markActive(1L);

        assertThatThrownBy(() -> service.startSleep(1L))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already active");
    }

    @Test
    void startSleep_throwsWhenNoConfig() {
        when(configRepository.findByUserId(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.startSleep(99L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("No PlaybackConfig found");
    }

    @Test
    void startSleep_loadsSonosCredentials() {
        PlaybackConfig config = buildSleepConfig("CLASSIC_FM", "classicfm-calm", null);
        config.setSonosRefreshToken("refresh-token");
        config.setSonosHouseholdId("hh-123");
        when(configRepository.findByUserId(1L)).thenReturn(Optional.of(config));
        when(userRepository.findById(1L)).thenReturn(Optional.of(User.builder().id(1L).username("testuser").build()));

        service.startSleep(1L);

        verify(sonosPlaybackService).setRefreshToken("refresh-token");
        verify(sonosPlaybackService).setHouseholdId("hh-123");
    }

    @Test
    void startSleep_emitsSleepStartedEvent() {
        PlaybackConfig config = buildSleepConfig("CLASSIC_FM", "classicfm-calm", null);
        when(configRepository.findByUserId(1L)).thenReturn(Optional.of(config));
        when(userRepository.findById(1L)).thenReturn(Optional.of(User.builder().id(1L).username("testuser").build()));

        service.startSleep(1L);

        verify(sseEmitterService).sendToUser(eq(1L), eq("sleep:started"), any());
    }

    // -- stopSleep --

    @Test
    void stopSleep_pausesPlayback() {
        PlaybackConfig config = buildSleepConfig("CLASSIC_FM", "classicfm-calm", null);
        when(configRepository.findByUserId(1L)).thenReturn(Optional.of(config));

        service.stopSleep(1L);

        verify(sonosPlaybackService).pause(List.of("player-1", "player-2"));
    }

    @Test
    void stopSleep_handlesNoConfig() {
        when(configRepository.findByUserId(99L)).thenReturn(Optional.empty());

        // Should not throw
        assertThatCode(() -> service.stopSleep(99L)).doesNotThrowAnyException();
    }

    @Test
    void stopSleep_emitsSleepStoppedEvent() {
        PlaybackConfig config = buildSleepConfig("CLASSIC_FM", "classicfm-calm", null);
        when(configRepository.findByUserId(1L)).thenReturn(Optional.of(config));

        service.markActive(1L);
        service.stopSleep(1L);

        verify(sseEmitterService).sendToUser(eq(1L), eq("sleep:stopped"), any());
    }

    // -- isActive --

    @Test
    void isActive_returnsFalseWhenNoSession() {
        assertThat(service.isActive(99L)).isFalse();
    }

    // -- getSleepState --

    @Test
    void getSleepState_returnsNullWhenNoSession() {
        assertThat(service.getSleepState(99L)).isNull();
    }

    @Test
    void getSleepState_returnsStateWhenActive() {
        service.markActive(1L);
        SleepRampState state = service.getSleepState(1L);
        assertThat(state).isNotNull();
        assertThat(state.currentVolume()).isEqualTo(40);
    }

    // -- resolvePlaybackService --

    @Test
    void resolvePlaybackService_returnsSonosForClassicFm() {
        assertThat(service.resolvePlaybackService("CLASSIC_FM")).isSameAs(sonosPlaybackService);
    }

    @Test
    void resolvePlaybackService_returnsSpotifyForSpotify() {
        assertThat(service.resolvePlaybackService("SPOTIFY")).isSameAs(spotifyPlaybackService);
    }

    @Test
    void resolvePlaybackService_defaultsToSonos() {
        assertThat(service.resolvePlaybackService(null)).isSameAs(sonosPlaybackService);
    }

    // -- resolveSource --

    @Test
    void resolveSource_returnsStreamForClassicFm() {
        PlaybackConfig config = buildSleepConfig("CLASSIC_FM", "classicfm-calm", null);

        PlaybackSource source = service.resolveSource(config);

        assertThat(source).isEqualTo(new PlaybackSource.Stream("http://media-ice.musicradio.com/ClassicFMCalmMP3"));
    }

    @Test
    void resolveSource_returnsPlaylistForSpotify() {
        PlaybackConfig config = buildSleepConfig("SPOTIFY", null, "playlist-456");

        PlaybackSource source = service.resolveSource(config);

        assertThat(source).isEqualTo(new PlaybackSource.Playlist("playlist-456"));
    }

    @Test
    void resolveSource_throwsWhenSleepStreamIdNull() {
        PlaybackConfig config = buildSleepConfig("CLASSIC_FM", null, null);

        assertThatThrownBy(() -> service.resolveSource(config))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("No sleep stream configured");
    }

    // -- resolveDeviceIds --

    @Test
    void resolveDeviceIds_returnsSonosDevices() {
        PlaybackConfig config = buildSleepConfig("CLASSIC_FM", "classicfm", null);

        assertThat(service.resolveDeviceIds(config)).containsExactly("player-1", "player-2");
    }

    @Test
    void resolveDeviceIds_returnsSpotifyDevice() {
        PlaybackConfig config = buildSleepConfig("SPOTIFY", null, "playlist-1");

        assertThat(service.resolveDeviceIds(config)).containsExactly("echo-1");
    }

    @Test
    void resolveDeviceIds_returnsEmptyWhenSonosNull() {
        PlaybackConfig config = PlaybackConfig.builder()
                .sleepServiceType("CLASSIC_FM")
                .build();

        assertThat(service.resolveDeviceIds(config)).isEmpty();
    }

    @Test
    void resolveDeviceIds_returnsEmptyWhenSpotifyNull() {
        PlaybackConfig config = PlaybackConfig.builder()
                .sleepServiceType("SPOTIFY")
                .build();

        assertThat(service.resolveDeviceIds(config)).isEmpty();
    }

    // -- Helpers --

    // -- buildRampSchedule --

    @Test
    void buildRampSchedule_linearProducesUniformSteps() {
        var schedule = service.buildRampSchedule(FadeCurve.LINEAR, 10, 5);

        // 10% at 2% steps = 5 steps
        assertThat(schedule).hasSize(5);
        assertThat(schedule.get(0).volume()).isEqualTo(8);
        assertThat(schedule.get(4).volume()).isEqualTo(0);

        // All intervals should be equal
        long interval = schedule.get(0).delayMs();
        for (var step : schedule) {
            assertThat(step.delayMs()).isEqualTo(interval);
        }
    }

    @Test
    void buildRampSchedule_logarithmicProducesVariableIntervals() {
        var schedule = service.buildRampSchedule(FadeCurve.LOGARITHMIC, 20, 5);

        // 20% at 1% steps = 20 steps
        assertThat(schedule).hasSize(20);
        assertThat(schedule.get(0).volume()).isEqualTo(19);
        assertThat(schedule.get(schedule.size() - 1).volume()).isEqualTo(0);

        // Early intervals should be shorter than late intervals
        long firstInterval = schedule.get(0).delayMs();
        long lastInterval = schedule.get(schedule.size() - 2).delayMs(); // -2 because last step goes to 0
        assertThat(firstInterval).isLessThan(lastInterval);
    }

    @Test
    void buildRampSchedule_totalDurationMatchesRampMinutes() {
        var schedule = service.buildRampSchedule(FadeCurve.LOGARITHMIC, 30, 10);
        long totalMs = schedule.stream().mapToLong(SleepService.RampStep::delayMs).sum();
        long expectedMs = 10L * 60_000;

        // Allow some rounding tolerance (each step has min 500ms floor)
        assertThat(totalMs).isBetween(expectedMs - 5000, expectedMs + 5000);
    }

    @Test
    void buildRampSchedule_alwaysEndsAtZero() {
        for (FadeCurve curve : FadeCurve.values()) {
            var schedule = service.buildRampSchedule(curve, 40, 5);
            assertThat(schedule.get(schedule.size() - 1).volume()).isEqualTo(0);
        }
    }

    @Test
    void resolveFadeCurve_defaultsToLogarithmic() {
        assertThat(service.resolveFadeCurve(null)).isEqualTo(FadeCurve.LOGARITHMIC);
        assertThat(service.resolveFadeCurve("UNKNOWN")).isEqualTo(FadeCurve.LOGARITHMIC);
    }

    @Test
    void resolveFadeCurve_parsesValidValues() {
        assertThat(service.resolveFadeCurve("LINEAR")).isEqualTo(FadeCurve.LINEAR);
        assertThat(service.resolveFadeCurve("LOGARITHMIC")).isEqualTo(FadeCurve.LOGARITHMIC);
        assertThat(service.resolveFadeCurve("linear")).isEqualTo(FadeCurve.LINEAR);
    }

    // -- Helpers --

    private PlaybackConfig buildSleepConfig(String serviceType, String streamId, String playlistId) {
        return PlaybackConfig.builder()
                .id(1L)
                .user(User.builder().id(1L).build())
                .sonosEnabled(true)
                .sleepServiceType(serviceType)
                .sleepStreamId(streamId)
                .sleepPlaylistId(playlistId)
                .sonosDeviceIds(List.of("player-1", "player-2"))
                .spotifyDeviceId("echo-1")
                .sleepRampMinutes(25)
                .build();
    }
}
