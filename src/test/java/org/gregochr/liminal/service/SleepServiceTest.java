package org.gregochr.liminal.service;

import org.gregochr.liminal.model.PlaybackConfig;
import org.gregochr.liminal.model.User;
import org.gregochr.liminal.repository.PlaybackConfigRepository;
import org.gregochr.liminal.repository.UserRepository;
import org.gregochr.sonos.SonosSubscriptionClient;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.calls;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SleepServiceTest {

    @Mock private PlaybackConfigRepository configRepository;
    @Mock private UserRepository userRepository;
    @Mock private SonosPlaybackService sonosPlaybackService;
    @Mock private SpotifyPlaybackService spotifyPlaybackService;
    @Mock private SseEmitterService sseEmitterService;
    @Mock private SonosEventService sonosEventService;
    @Mock private SonosSubscriptionClient sonosSubscriptionClient;
    @Mock private NotificationService notificationService;
    @Mock private HueService hueService;
    @Mock private DuskLightFadeScheduler duskLightFadeScheduler;

    private SleepService service;

    @BeforeEach
    void setUp() {
        service = new SleepService(configRepository, userRepository, sonosPlaybackService, spotifyPlaybackService,
                sseEmitterService, sonosEventService, sonosSubscriptionClient, notificationService,
                hueService, duskLightFadeScheduler) {
            @Override
            void sleep(long millis) {
                // no-op in tests
            }
        };
    }

    // -- runSleepRamp --

    @Test
    void runSleepRamp_reportsALinkageErrorInsteadOfDyingSilently() {
        // Regression: a dependency upgrade left the vendored Sonos client throwing
        // IncompatibleClassChangeError on every call. That is an Error, not an Exception, so the
        // handler that emits sleep:failed never ran — the ramp died while the finally block still
        // tore the session down, leaving the UI showing a fade that was not running. The user
        // goes to bed believing the music will stop.
        PlaybackConfig config = buildSleepConfig("CLASSIC_FM", "classicfm-calm", null);
        config.setSleepRampMinutes(5);

        doThrow(new IncompatibleClassChangeError(
                        "Class org.springframework.http.HttpHeaders does not implement "
                                + "the requested interface org.springframework.util.MultiValueMap"))
                .when(sonosPlaybackService).startPlayback(any(), any(), any());

        service.markActive(1L);
        service.runSleepRamp(1L, "testuser", config);

        verify(sseEmitterService).sendToUser(eq(1L), eq("sleep:failed"), argThat(payload ->
                String.valueOf(((java.util.Map<?, ?>) payload).get("error"))
                        .contains("does not implement the requested interface")));
        verify(sseEmitterService, never()).sendToUser(eq(1L), eq("sleep:stopped"), any());
    }

    @Test
    void runSleepRamp_startsPlaybackAndRampsDownFromCurrentVolume() {
        PlaybackConfig config = buildSleepConfig("CLASSIC_FM", "classicfm-calm", null);
        config.setSleepRampMinutes(5);

        when(sonosPlaybackService.getVolume(eq(List.of("player-1", "player-2")), eq(config))).thenReturn(30);

        service.markActive(1L);
        service.runSleepRamp(1L, "testuser", config);

        verify(sonosPlaybackService).startPlayback(
                eq(new PlaybackSource.Stream("http://media-ice.musicradio.com/ClassicFMCalmMP3")),
                eq(List.of("player-1", "player-2")), eq(config));

        // Should NOT force volume to 40 — reads current volume instead
        verify(sonosPlaybackService, never()).setVolume(eq(List.of("player-1", "player-2")), eq(40), eq(config));

        // Final step should set volume to 0
        verify(sonosPlaybackService).setVolume(eq(List.of("player-1", "player-2")), eq(0), eq(config));

        // Should pause at the end
        verify(sonosPlaybackService).pause(eq(List.of("player-1", "player-2")), eq(config));
    }

    @Test
    void runSleepRamp_skipsStartPlaybackWhenAlreadyPlaying() {
        PlaybackConfig config = buildSleepConfig("CLASSIC_FM", "classicfm-calm", null);
        config.setSleepRampMinutes(5);

        when(sonosPlaybackService.isPlaying(eq(List.of("player-1", "player-2")), eq(config))).thenReturn(true);
        when(sonosPlaybackService.getVolume(eq(List.of("player-1", "player-2")), eq(config))).thenReturn(20);

        service.markActive(1L);
        service.runSleepRamp(1L, "testuser", config);

        // Should NOT call startPlayback at all — already playing
        verify(sonosPlaybackService, never()).startPlayback(any(), any(), any());

        // Should still ramp and pause
        verify(sonosPlaybackService).setVolume(eq(List.of("player-1", "player-2")), eq(0), eq(config));
        verify(sonosPlaybackService).pause(eq(List.of("player-1", "player-2")), eq(config));
    }

    @Test
    void runSleepRamp_usesDefaultVolumeWhenGetVolumeReturnsZero() {
        PlaybackConfig config = buildSleepConfig("CLASSIC_FM", "classicfm-calm", null);
        config.setSleepRampMinutes(5);

        when(sonosPlaybackService.getVolume(eq(List.of("player-1", "player-2")), eq(config))).thenReturn(0);

        service.markActive(1L);
        service.runSleepRamp(1L, "testuser", config);

        // Should fall back to DEFAULT_START_VOLUME (40) for ramp calculation
        verify(sonosPlaybackService).startPlayback(
                eq(new PlaybackSource.Stream("http://media-ice.musicradio.com/ClassicFMCalmMP3")),
                eq(List.of("player-1", "player-2")), eq(config));
        verify(sonosPlaybackService).pause(eq(List.of("player-1", "player-2")), eq(config));
    }

    @Test
    void runSleepRamp_usesSpotifyWhenConfigured() {
        PlaybackConfig config = buildSleepConfig("SPOTIFY", null, "sleep-playlist-1");
        config.setSleepRampMinutes(5);

        when(spotifyPlaybackService.getVolume(eq(List.of("echo-1")), eq(config))).thenReturn(50);

        service.markActive(1L);
        service.runSleepRamp(1L, "testuser", config);

        verify(spotifyPlaybackService).startPlayback(
                eq(new PlaybackSource.Playlist("sleep-playlist-1")),
                eq(List.of("echo-1")), eq(config));
        verify(spotifyPlaybackService).setVolume(eq(List.of("echo-1")), eq(0), eq(config));
        verify(spotifyPlaybackService).pause(eq(List.of("echo-1")), eq(config));
    }

    @Test
    void runSleepRamp_usesDefaultRampWhenNull() {
        PlaybackConfig config = buildSleepConfig("CLASSIC_FM", "classicfm", null);
        config.setSleepRampMinutes(null);

        when(sonosPlaybackService.getVolume(eq(List.of("player-1", "player-2")), eq(config))).thenReturn(30);

        service.markActive(1L);
        service.runSleepRamp(1L, "testuser", config);

        // Should still complete without error using default 25 min ramp
        verify(sonosPlaybackService).startPlayback(
                eq(new PlaybackSource.Stream("http://media-ice.musicradio.com/ClassicFMMP3")),
                eq(List.of("player-1", "player-2")), eq(config));
        verify(sonosPlaybackService).pause(eq(List.of("player-1", "player-2")), eq(config));
    }

    @Test
    void runSleepRamp_volumeNeverGoesNegative() {
        PlaybackConfig config = buildSleepConfig("CLASSIC_FM", "classicfm-calm", null);
        config.setSleepRampMinutes(100); // More minutes than volume steps

        when(sonosPlaybackService.getVolume(eq(List.of("player-1", "player-2")), eq(config))).thenReturn(30);

        service.markActive(1L);
        service.runSleepRamp(1L, "testuser", config);

        // Capture all setVolume calls
        ArgumentCaptor<Integer> volumeCaptor = ArgumentCaptor.forClass(Integer.class);
        verify(sonosPlaybackService, atLeastOnce())
                .setVolume(eq(List.of("player-1", "player-2")), volumeCaptor.capture(), eq(config));

        // No volume should be negative
        for (int vol : volumeCaptor.getAllValues()) {
            assertThat(vol).isGreaterThanOrEqualTo(0);
        }

        // Final call should be pause
        verify(sonosPlaybackService).pause(eq(List.of("player-1", "player-2")), eq(config));
    }

    @Test
    void runSleepRamp_abortsWhenSessionRemoved() {
        PlaybackConfig config = buildSleepConfig("CLASSIC_FM", "classicfm-calm", null);
        config.setSleepRampMinutes(30);

        when(sonosPlaybackService.getVolume(eq(List.of("player-1", "player-2")), eq(config))).thenReturn(30);

        // Mark active, then simulate user stopping mid-ramp
        service.markActive(1L);

        // Override sleep() to remove active session on first call — simulates user stop
        SleepService stoppingService = new SleepService(configRepository, userRepository,
                sonosPlaybackService, spotifyPlaybackService, sseEmitterService,
                sonosEventService, sonosSubscriptionClient, notificationService,
                hueService, duskLightFadeScheduler) {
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

        // Playback starts but ramp exits after session removed. The assertion is that
        // these calls never happen at all, so any() on every argument is the strongest
        // check available — pinning args would only narrow which "never" we're proving.
        verify(sonosPlaybackService).startPlayback(
                eq(new PlaybackSource.Stream("http://media-ice.musicradio.com/ClassicFMCalmMP3")),
                eq(List.of("player-1", "player-2")), eq(config));
        verify(sonosPlaybackService, never()).setVolume(any(), eq(0), any());
        verify(sonosPlaybackService, never()).pause(any(), any());
    }

    @Test
    void runSleepRamp_handlesPlaybackException() {
        PlaybackConfig config = buildSleepConfig("CLASSIC_FM", "classicfm", null);
        config.setSleepRampMinutes(5);

        // runSleepRamp now returns immediately when there is no session — in production it is
        // only ever reached via startSleep, which creates one. Without this the method exits
        // before startPlayback and the stub below is never used.
        service.markActive(1L);

        // any() throughout: this test is about surviving ANY exception from startPlayback,
        // not about which device/config triggered it.
        doThrow(new RuntimeException("API error")).when(sonosPlaybackService).startPlayback(any(), any(), any());

        // Should not throw — error is logged
        assertThatCode(() -> service.runSleepRamp(1L, "testuser", config)).doesNotThrowAnyException();
    }

    @Test
    void runSleepRamp_emitsProgressEvents() {
        PlaybackConfig config = buildSleepConfig("CLASSIC_FM", "classicfm-calm", null);
        config.setSleepRampMinutes(5);

        when(sonosPlaybackService.getVolume(eq(List.of("player-1", "player-2")), eq(config))).thenReturn(30);

        service.markActive(1L);
        service.runSleepRamp(1L, "testuser", config);

        // Should emit sleep:progress for each step (including initial state) — payload
        // varies per step, so the map itself is not pinned here
        verify(sseEmitterService, atLeastOnce()).sendToUser(eq(1L), eq("sleep:progress"), any());
        // Should emit sleep:stopped with the completion reason when complete
        verify(sseEmitterService).sendToUser(eq(1L), eq("sleep:stopped"), eq(Map.of("reason", "complete")));
    }

    // -- Ramp resilience --

    @Test
    void runSleepRamp_continuesAfterStepFailure() {
        PlaybackConfig config = buildSleepConfig("CLASSIC_FM", "classicfm-calm", null);
        config.setSleepRampMinutes(5);

        when(sonosPlaybackService.getVolume(eq(List.of("player-1", "player-2")), eq(config))).thenReturn(10);

        // Fail the first setVolume call regardless of which step it lands on, succeed the rest
        doThrow(new RuntimeException("transient"))
                .doNothing()
                .when(sonosPlaybackService).setVolume(eq(List.of("player-1", "player-2")), anyInt(), eq(config));

        service.markActive(1L);
        service.runSleepRamp(1L, "testuser", config);

        // Ramp should complete — pause called at end
        verify(sonosPlaybackService).pause(eq(List.of("player-1", "player-2")), eq(config));
    }

    @Test
    void runSleepRamp_retriesWithinBudget() {
        PlaybackConfig config = buildSleepConfig("CLASSIC_FM", "classicfm-calm", null);
        config.setSleepRampMinutes(5);

        when(sonosPlaybackService.getVolume(eq(List.of("player-1", "player-2")), eq(config))).thenReturn(4); // 2 steps

        // Fail first attempt, succeed second
        doThrow(new RuntimeException("fail"))
                .doNothing()
                .when(sonosPlaybackService).setVolume(eq(List.of("player-1", "player-2")), eq(2), eq(config));

        service.markActive(1L);
        service.runSleepRamp(1L, "testuser", config);

        // Should have retried and succeeded
        verify(sonosPlaybackService, atLeast(2)).setVolume(eq(List.of("player-1", "player-2")), eq(2), eq(config));
        verify(sonosPlaybackService).pause(eq(List.of("player-1", "player-2")), eq(config));
    }

    @Test
    void runSleepRamp_sendsNotificationAfter5ConsecutiveFailures() {
        PlaybackConfig config = buildSleepConfig("CLASSIC_FM", "classicfm-calm", null);
        config.setSleepRampMinutes(5);

        // 10 steps
        when(sonosPlaybackService.getVolume(eq(List.of("player-1", "player-2")), eq(config))).thenReturn(20);

        // Fail all setVolume calls regardless of the target volume
        doThrow(new RuntimeException("always fail"))
                .when(sonosPlaybackService).setVolume(eq(List.of("player-1", "player-2")), anyInt(), eq(config));

        service.markActive(1L);
        service.runSleepRamp(1L, "testuser", config);

        // Should send push notification after 5 consecutive failures
        verify(notificationService).sendToUser(eq(1L), eq("Sleep Ramp Struggling"), anyString());

        // Should send ramp:struggling SSE event with the exact failure count
        verify(sseEmitterService).sendToUser(eq(1L), eq("ramp:struggling"),
                eq(Map.of("consecutiveErrors", 5, "notificationSent", true)));

        // Ramp should still complete (not abort)
        verify(sonosPlaybackService).pause(eq(List.of("player-1", "player-2")), eq(config));
    }

    @Test
    void executeWithBoundedRetry_budgetNeverExceedsInterval() {
        long intervalMs = 5000; // 5 seconds

        // Always fail
        Runnable alwaysFails = () -> {
            throw new RuntimeException("fail");
        };

        long start = System.currentTimeMillis();
        boolean result = service.executeWithBoundedRetry(alwaysFails, intervalMs, "test", 10, 8, 1, 5);
        long elapsed = System.currentTimeMillis() - start;

        assertThat(result).isFalse();
        // Budget is 75% of 5000 = 3750ms. With no-op sleep, elapsed should be well under.
        assertThat(elapsed).isLessThan((long) (intervalMs * 0.75) + 500); // 500ms tolerance
    }

    @Test
    void executeWithBoundedRetry_succeedsOnFirstAttemptWithoutRetrying() {
        AtomicInteger calls = new AtomicInteger();
        Runnable action = calls::incrementAndGet;

        boolean result = service.executeWithBoundedRetry(action, 5000, "test", 10, 8, 1, 5);

        assertThat(result).isTrue();
        assertThat(calls.get()).isEqualTo(1);
    }

    @Test
    void executeWithBoundedRetry_succeedsAfterOneRetryWithinBudget() {
        AtomicInteger calls = new AtomicInteger();
        Runnable action = () -> {
            if (calls.incrementAndGet() == 1) {
                throw new RuntimeException("transient");
            }
        };

        // Generous interval — plenty of budget for one retry
        boolean result = service.executeWithBoundedRetry(action, 10_000, "test", 10, 8, 1, 5);

        assertThat(result).isTrue();
        assertThat(calls.get()).isEqualTo(2);
    }

    @Test
    void executeWithBoundedRetry_exhaustsMaxRetryAttemptsThenReturnsFalse() {
        AtomicInteger calls = new AtomicInteger();
        Runnable alwaysFails = () -> {
            calls.incrementAndGet();
            throw new RuntimeException("fail");
        };

        // Generous interval so the budget itself never cuts a retry short —
        // this isolates the MAX_RETRY_ATTEMPTS=3 cap as the reason it stops.
        boolean result = service.executeWithBoundedRetry(alwaysFails, 100_000, "test", 10, 8, 1, 5);

        assertThat(result).isFalse();
        assertThat(calls.get()).isEqualTo(3);
    }

    @Test
    void executeWithBoundedRetry_budgetSmallerThanFirstDelayStopsAfterOneAttempt() {
        AtomicInteger calls = new AtomicInteger();
        Runnable alwaysFails = () -> {
            calls.incrementAndGet();
            throw new RuntimeException("fail");
        };

        // Budget = 75% of 1000ms = 750ms, which is less than the first backoff delay
        // (1000ms), so the capped delay consumes the entire budget on attempt 1.
        boolean result = service.executeWithBoundedRetry(alwaysFails, 1000, "test", 10, 8, 1, 5);

        assertThat(result).isFalse();
        assertThat(calls.get()).isEqualTo(1);
    }

    @Test
    void executeWithBoundedRetry_returnsFalseImmediatelyWhenCircuitBreakerOpen() {
        CircuitBreaker openCircuitBreaker = CircuitBreaker.ofDefaults("sleep-test");
        openCircuitBreaker.transitionToOpenState();
        CallNotPermittedException cbOpen =
                CallNotPermittedException.createCallNotPermittedException(openCircuitBreaker);

        AtomicInteger calls = new AtomicInteger();
        Runnable action = () -> {
            calls.incrementAndGet();
            throw cbOpen;
        };

        // Generous interval — if this retried like a normal failure it would have budget to.
        boolean result = service.executeWithBoundedRetry(action, 100_000, "test", 10, 8, 1, 5);

        assertThat(result).isFalse();
        assertThat(calls.get()).isEqualTo(1);
    }

    // -- Periodic playback verification (Sonos) --

    @Test
    void runSleepRamp_periodicVerificationRestartsDroppedPlayback() {
        PlaybackConfig config = buildSleepConfig("CLASSIC_FM", "classicfm-calm", null);
        config.setSleepRampMinutes(5);

        when(sonosPlaybackService.getLastGroupId(config)).thenReturn("group-1");
        // Never playing — 20% start volume gives 20 LOGARITHMIC steps, so verification
        // (every 5th step) fires 4 times, each finding playback still dropped.
        when(sonosPlaybackService.isPlaying(eq(List.of("player-1", "player-2")), eq(config))).thenReturn(false);
        when(sonosPlaybackService.getVolume(eq(List.of("player-1", "player-2")), eq(config))).thenReturn(20);

        service.markActive(1L);
        service.runSleepRamp(1L, "testuser", config);

        PlaybackSource.Stream expectedSource =
                new PlaybackSource.Stream("http://media-ice.musicradio.com/ClassicFMCalmMP3");

        // Initial start (not-playing at entry) plus at least one verification-triggered restart
        verify(sonosPlaybackService, atLeast(2))
                .startPlayback(eq(expectedSource), eq(List.of("player-1", "player-2")), eq(config));

        verify(sseEmitterService, atLeastOnce()).sendToUser(eq(1L), eq("playback:dropped"),
                eq(Map.of("groupId", "group-1", "detectedBy", "verification")));
        verify(sseEmitterService, atLeastOnce()).sendToUser(eq(1L), eq("playback:recovered"),
                eq(Map.of("groupId", "group-1")));
    }

    @Test
    void runSleepRamp_periodicVerificationSkipsRestartWhenStillPlaying() {
        PlaybackConfig config = buildSleepConfig("CLASSIC_FM", "classicfm-calm", null);
        config.setSleepRampMinutes(5);

        when(sonosPlaybackService.getLastGroupId(config)).thenReturn("group-1");
        when(sonosPlaybackService.isPlaying(eq(List.of("player-1", "player-2")), eq(config))).thenReturn(true);
        when(sonosPlaybackService.getVolume(eq(List.of("player-1", "player-2")), eq(config))).thenReturn(20);

        service.markActive(1L);
        service.runSleepRamp(1L, "testuser", config);

        // Already playing at entry, and every periodic check confirms it's still playing
        verify(sonosPlaybackService, never()).startPlayback(any(), any(), any());
        verify(sseEmitterService, never()).sendToUser(eq(1L), eq("playback:dropped"), any());
        verify(sseEmitterService, never()).sendToUser(eq(1L), eq("playback:recovered"), any());
    }

    // -- Hue failures must never interrupt the sleep flow --

    @Test
    void stopSleep_aFailedHueCommandDoesNotStopTheStopFromCompleting() {
        PlaybackConfig config = buildSleepConfig("CLASSIC_FM", "classicfm-calm", null);
        config.setHueEnabled(true);
        config.setHueRoomIds(List.of("gl-1"));
        when(configRepository.findByUserId(1L)).thenReturn(Optional.of(config));
        // HueService now throws on a failed command so that its breaker can record it
        doThrow(new HueCommandException("setOn", List.of("gl-1")))
                .when(hueService).setOn(List.of("gl-1"), false, config);

        service.markActive(1L);
        assertThatNoException().isThrownBy(() -> service.stopSleep(1L));

        verify(sonosPlaybackService).pause(eq(List.of("player-1", "player-2")), eq(config));
        verify(duskLightFadeScheduler).cancelFade(1L);
        assertThat(service.isActive(1L)).isFalse();
    }

    @Test
    void stopSleep_anOpenHueBreakerDoesNotStopTheStopFromCompleting() {
        PlaybackConfig config = buildSleepConfig("CLASSIC_FM", "classicfm-calm", null);
        config.setHueEnabled(true);
        config.setHueRoomIds(List.of("gl-1"));
        when(configRepository.findByUserId(1L)).thenReturn(Optional.of(config));
        CircuitBreaker openBreaker = CircuitBreaker.ofDefaults("hue-test");
        openBreaker.transitionToOpenState();
        doThrow(CallNotPermittedException.createCallNotPermittedException(openBreaker))
                .when(hueService).setOn(List.of("gl-1"), false, config);

        service.markActive(1L);
        assertThatNoException().isThrownBy(() -> service.stopSleep(1L));

        verify(sonosPlaybackService).pause(eq(List.of("player-1", "player-2")), eq(config));
        assertThat(service.isActive(1L)).isFalse();
    }

    // -- Playback verification: "not playing" and "could not ask" are different answers --

    @Test
    void periodicVerification_doesNotRestartPlaybackWhenTheCheckErrors() {
        PlaybackConfig config = buildSleepConfig("CLASSIC_FM", "classicfm-calm", null);
        config.setSleepRampMinutes(5);

        when(sonosPlaybackService.getLastGroupId(config)).thenReturn("group-1");
        // First call is the entry check (speaker idle, so playback starts). Every periodic
        // verification after that errors, as when api.ws.sonos.com answers 503: the speaker is
        // in fact still playing, and a restart would replay the stream from the top.
        when(sonosPlaybackService.isPlaying(eq(List.of("player-1", "player-2")), eq(config)))
                .thenReturn(false)
                .thenThrow(new RuntimeException("503 Service Unavailable"));
        when(sonosPlaybackService.getVolume(eq(List.of("player-1", "player-2")), eq(config))).thenReturn(20);

        service.markActive(1L);
        service.runSleepRamp(1L, "testuser", config);

        // Exactly one start — the entry one. Four verifications ran and none restarted anything.
        verify(sonosPlaybackService, times(1)).startPlayback(
                eq(new PlaybackSource.Stream("http://media-ice.musicradio.com/ClassicFMCalmMP3")),
                eq(List.of("player-1", "player-2")), eq(config));
        verify(sseEmitterService, never()).sendToUser(eq(1L), eq("playback:dropped"), any());
        verify(sseEmitterService, never()).sendToUser(eq(1L), eq("playback:recovered"), any());
        // The ramp itself is unaffected
        verify(sonosPlaybackService).setVolume(eq(List.of("player-1", "player-2")), eq(0), eq(config));
        verify(sonosPlaybackService).pause(eq(List.of("player-1", "player-2")), eq(config));
    }

    @Test
    void periodicVerification_doesNotRestartPlaybackWhenTheCircuitBreakerIsOpen() {
        PlaybackConfig config = buildSleepConfig("CLASSIC_FM", "classicfm-calm", null);
        config.setSleepRampMinutes(5);
        CircuitBreaker openBreaker = CircuitBreaker.ofDefaults("sonos-test");
        openBreaker.transitionToOpenState();

        when(sonosPlaybackService.getLastGroupId(config)).thenReturn("group-1");
        when(sonosPlaybackService.isPlaying(eq(List.of("player-1", "player-2")), eq(config)))
                .thenReturn(false)
                .thenThrow(CallNotPermittedException.createCallNotPermittedException(openBreaker));
        when(sonosPlaybackService.getVolume(eq(List.of("player-1", "player-2")), eq(config))).thenReturn(20);

        service.markActive(1L);
        service.runSleepRamp(1L, "testuser", config);

        // Nothing was asked, so nothing is known — and startPlayback would be rejected by the
        // same open breaker anyway.
        verify(sonosPlaybackService, times(1)).startPlayback(
                eq(new PlaybackSource.Stream("http://media-ice.musicradio.com/ClassicFMCalmMP3")),
                eq(List.of("player-1", "player-2")), eq(config));
        verify(sseEmitterService, never()).sendToUser(eq(1L), eq("playback:dropped"), any());
    }

    @Test
    void periodicVerification_stillRestartsPlaybackThatGenuinelyStopped() {
        PlaybackConfig config = buildSleepConfig("CLASSIC_FM", "classicfm-calm", null);
        config.setSleepRampMinutes(5);

        when(sonosPlaybackService.getLastGroupId(config)).thenReturn("group-1");
        // Sonos answers every time, and the answer is "not playing". Restart is correct here;
        // the fix must not have traded one failure for the other.
        when(sonosPlaybackService.isPlaying(eq(List.of("player-1", "player-2")), eq(config))).thenReturn(false);
        when(sonosPlaybackService.getVolume(eq(List.of("player-1", "player-2")), eq(config))).thenReturn(20);

        service.markActive(1L);
        service.runSleepRamp(1L, "testuser", config);

        // Entry start + one restart per verification (steps 5, 10, 15, 20)
        verify(sonosPlaybackService, times(5)).startPlayback(
                eq(new PlaybackSource.Stream("http://media-ice.musicradio.com/ClassicFMCalmMP3")),
                eq(List.of("player-1", "player-2")), eq(config));
        verify(sseEmitterService, times(4)).sendToUser(eq(1L), eq("playback:dropped"),
                eq(Map.of("groupId", "group-1", "detectedBy", "verification")));
        verify(sseEmitterService, times(4)).sendToUser(eq(1L), eq("playback:recovered"),
                eq(Map.of("groupId", "group-1")));
    }

    @Test
    void entryCheckThatErrorsStartsPlaybackRatherThanSkippingIt() {
        PlaybackConfig config = buildSleepConfig("CLASSIC_FM", "classicfm-calm", null);
        config.setSleepRampMinutes(5);

        // The fail-safe direction: not knowing whether the speaker is playing must not skip
        // the start and leave the sleeper in silence.
        when(sonosPlaybackService.isPlaying(eq(List.of("player-1", "player-2")), eq(config)))
                .thenThrow(new RuntimeException("503 Service Unavailable"));
        when(sonosPlaybackService.getVolume(eq(List.of("player-1", "player-2")), eq(config))).thenReturn(20);

        service.markActive(1L);
        service.runSleepRamp(1L, "testuser", config);

        verify(sonosPlaybackService).startPlayback(
                eq(new PlaybackSource.Stream("http://media-ice.musicradio.com/ClassicFMCalmMP3")),
                eq(List.of("player-1", "player-2")), eq(config));
        verify(sseEmitterService, never()).sendToUser(eq(1L), eq("sleep:failed"), any());
        verify(sonosPlaybackService).pause(eq(List.of("player-1", "player-2")), eq(config));
    }

    @Test
    void volumeReadThatErrorsFallsBackToTheDefaultInsteadOfFailingTheRamp() {
        PlaybackConfig config = buildSleepConfig("CLASSIC_FM", "classicfm-calm", null);
        config.setSleepRampMinutes(5);

        // getVolume used to swallow its own errors and return 0, which this method turns into
        // the default start volume. It now throws, so that outcome must be reached on purpose.
        when(sonosPlaybackService.getVolume(eq(List.of("player-1", "player-2")), eq(config)))
                .thenThrow(new RuntimeException("503 Service Unavailable"));

        service.markActive(1L);
        service.runSleepRamp(1L, "testuser", config);

        verify(sseEmitterService, never()).sendToUser(eq(1L), eq("sleep:failed"), any());
        verify(sseEmitterService).sendToUser(eq(1L), eq("sleep:progress"),
                eq(Map.of("volume", 40, "step", 0, "totalSteps",
                        service.buildRampSchedule(FadeCurve.LOGARITHMIC, 40, 5).size())));
        verify(sonosPlaybackService).setVolume(eq(List.of("player-1", "player-2")), eq(0), eq(config));
        verify(sonosPlaybackService).pause(eq(List.of("player-1", "player-2")), eq(config));
    }

    // -- Circuit breaker opening mid-ramp (reachable now that read failures are recorded) --

    @Test
    void rampSkipsStepsWhileTheBreakerIsOpenWithoutRetryingThemAndRecoversWhenItCloses() {
        PlaybackConfig config = buildSleepConfig("CLASSIC_FM", "classicfm-calm", null);
        config.setSleepRampMinutes(5);
        CircuitBreaker openBreaker = CircuitBreaker.ofDefaults("sonos-test");
        openBreaker.transitionToOpenState();
        CallNotPermittedException rejected = CallNotPermittedException.createCallNotPermittedException(openBreaker);

        when(sonosPlaybackService.getVolume(eq(List.of("player-1", "player-2")), eq(config))).thenReturn(20);
        // The first six volume steps are rejected by an open breaker; the rest go through.
        org.mockito.stubbing.Stubber rejectSix = doThrow(rejected);
        for (int i = 1; i < 6; i++) {
            rejectSix = rejectSix.doThrow(rejected);
        }
        rejectSix.doNothing()
                .when(sonosPlaybackService).setVolume(eq(List.of("player-1", "player-2")), anyInt(), eq(config));

        service.markActive(1L);
        service.runSleepRamp(1L, "testuser", config);

        int steps = service.buildRampSchedule(FadeCurve.LOGARITHMIC, 20, 5).size();

        // One call per step, rejected or not: an open breaker is never retried. If it were,
        // the six rejected steps would each cost three calls.
        verify(sonosPlaybackService, times(steps))
                .setVolume(eq(List.of("player-1", "player-2")), anyInt(), eq(config));
        // Five consecutive rejections raise the alert once, and the ramp then reports recovery.
        verify(notificationService).sendToUser(eq(1L), eq("Sleep Ramp Struggling"), anyString());
        verify(sseEmitterService).sendToUser(eq(1L), eq("ramp:recovered"), eq(Map.of()));
        // Volume is absolute per step, so the ramp catches up and finishes at silence.
        verify(sonosPlaybackService).setVolume(eq(List.of("player-1", "player-2")), eq(0), eq(config));
        verify(sonosPlaybackService).pause(eq(List.of("player-1", "player-2")), eq(config));
        verify(sseEmitterService).sendToUser(eq(1L), eq("sleep:stopped"), eq(Map.of("reason", "complete")));
    }

    // -- Characterised defects (see PR description — not fixed in this phase) --

    @Test
    void stopSleep_duringOpeningNetworkCallsEndsTheRamp() {
        // Regression test for a fixed defect. stopSleep() used to signal cancellation by
        // removing the map entry, and runSleepRamp() re-inserted it once the opening network
        // calls (isPlaying/startPlayback/getVolume) returned — silently undoing the Stop, and
        // then restarting playback when the verification poll noticed it was paused.
        // Cancellation is now a flag on the session, which no later write can clear.
        PlaybackConfig config = buildSleepConfig("CLASSIC_FM", "classicfm-calm", null);
        config.setSleepRampMinutes(5);

        SleepService raceService = new SleepService(configRepository, userRepository,
                sonosPlaybackService, spotifyPlaybackService, sseEmitterService,
                sonosEventService, sonosSubscriptionClient, notificationService,
                hueService, duskLightFadeScheduler) {
            @Override
            void sleep(long millis) {
                // no-op — the ramp loop's per-step sleep
            }
        };
        when(configRepository.findByUserId(1L)).thenReturn(Optional.of(config));
        // User calls Stop while getVolume() (an "opening network call") is still in flight.
        when(sonosPlaybackService.getVolume(eq(List.of("player-1", "player-2")), eq(config)))
                .thenAnswer(invocation -> {
                    raceService.stopSleep(1L);
                    return 30;
                });

        raceService.markActive(1L);
        raceService.runSleepRamp(1L, "testuser", config);

        // "sleep:stopped"/"complete" is only ever sent by the normal end-of-ramp path;
        // stopSleep() sends "reason":"user". Its absence is what proves the ramp abandoned
        // itself rather than running to completion over the top of the user's Stop.
        verify(sseEmitterService, never())
                .sendToUser(eq(1L), eq("sleep:stopped"), eq(Map.of("reason", "complete")));
    }

    @Test
    void runSleepRamp_deregistersSonosRampContextOnUserStop() {
        // Regression test for a fixed defect. deregisterRamp() used to run only on the
        // normal-completion path, so a user-stop returned early and left the ramp context
        // registered — after which a stale "paused" callback for that group could restart
        // the playback the user had just stopped. Cleanup now lives in a finally block.
        PlaybackConfig config = buildSleepConfig("CLASSIC_FM", "classicfm-calm", null);
        config.setSleepRampMinutes(30);

        when(sonosPlaybackService.getLastGroupId(config)).thenReturn("group-1");
        when(sonosPlaybackService.getVolume(eq(List.of("player-1", "player-2")), eq(config))).thenReturn(30);

        SleepService stoppingService = new SleepService(configRepository, userRepository,
                sonosPlaybackService, spotifyPlaybackService, sseEmitterService,
                sonosEventService, sonosSubscriptionClient, notificationService,
                hueService, duskLightFadeScheduler) {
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

        // registerRamp happened at the start of the run — group id pinned, the context
        // object itself left any() since this test's point is the cleanup, not the
        // context's contents (covered by the other runSleepRamp Sonos tests).
        verify(sonosEventService).registerRamp(eq("group-1"), any());
        // ...and the user-stop path now cleans it up too, not just normal completion.
        verify(sonosEventService).deregisterRamp("group-1");
        verify(sonosSubscriptionClient).unsubscribeAll(eq("group-1"), any());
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
    void startSleep_emitsSleepStartedEvent() {
        PlaybackConfig config = buildSleepConfig("CLASSIC_FM", "classicfm-calm", null);
        when(configRepository.findByUserId(1L)).thenReturn(Optional.of(config));
        when(userRepository.findById(1L)).thenReturn(Optional.of(User.builder().id(1L).username("testuser").build()));

        service.startSleep(1L);

        verify(sseEmitterService).sendToUser(eq(1L), eq("sleep:started"), eq(Map.of("rampMinutes", 25)));
    }

    // -- stopSleep --

    @Test
    void stopSleep_pausesPlayback() {
        PlaybackConfig config = buildSleepConfig("CLASSIC_FM", "classicfm-calm", null);
        when(configRepository.findByUserId(1L)).thenReturn(Optional.of(config));

        service.stopSleep(1L);

        verify(sonosPlaybackService).pause(eq(List.of("player-1", "player-2")), eq(config));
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

        verify(sseEmitterService).sendToUser(eq(1L), eq("sleep:stopped"), eq(Map.of("reason", "user")));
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
        // Config PK (501) intentionally differs from the owning user's id (1, used
        // throughout as the acting userId) — SleepService never reads config.getId(),
        // but a fixture should not give two distinct entities the same id anyway.
        return PlaybackConfig.builder()
                .id(501L)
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
