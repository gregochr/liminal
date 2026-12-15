package org.gregochr.liminal.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.gregochr.liminal.model.PlaybackConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class SonosEventServiceTest {

    @Mock private SonosPlaybackService sonosPlaybackService;
    @Mock private SseEmitterService sseEmitterService;
    @Mock private NotificationService notificationService;

    private SonosEventService service;
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        service = new SonosEventService(sonosPlaybackService, sseEmitterService, notificationService);
    }

    @Test
    void handleEvent_ignoresUnknownGroupId() {
        ObjectNode body = mapper.createObjectNode();
        body.put("playbackState", "PLAYBACK_STATE_PAUSED");

        // No exception, no interactions
        service.handleEvent("playback", "playbackStatus", "groupId", "unknown-group", "hh-1", body);

        verifyNoInteractions(sseEmitterService);
    }

    @Test
    void handleEvent_triggersRecoveryOnPlaybackDrop() {
        SonosEventService.ActiveRampContext ctx = new SonosEventService.ActiveRampContext(
                1L, "testuser", null, "CLASSIC_FM",
                new PlaybackSource.Stream("http://stream.url"),
                List.of("player-1"), true, null);

        service.registerRamp("group-1", ctx);

        ObjectNode body = mapper.createObjectNode();
        body.put("playbackState", "PLAYBACK_STATE_PAUSED");

        service.handleEvent("playback", "playbackStatus", "groupId", "group-1", "hh-1", body);

        // Should attempt restart — ctx() carries no PlaybackConfig, so the restart call passes null
        verify(sonosPlaybackService).startPlayback(
                eq(new PlaybackSource.Stream("http://stream.url")),
                eq(List.of("player-1")), isNull());

        // Should send SSE events
        verify(sseEmitterService).sendToUser(eq(1L), eq("playback:dropped"),
                eq(Map.of("groupId", "group-1", "detectedBy", "callback")));
        verify(sseEmitterService).sendToUser(eq(1L), eq("playback:recovered"),
                eq(Map.of("groupId", "group-1")));
    }

    @Test
    void handleEvent_sendsNotificationOnRestartFailure() {
        SonosEventService.ActiveRampContext ctx = new SonosEventService.ActiveRampContext(
                1L, "testuser", null, "CLASSIC_FM",
                new PlaybackSource.Stream("http://stream.url"),
                List.of("player-1"), true, null);

        service.registerRamp("group-1", ctx);

        doThrow(new RuntimeException("API error")).when(sonosPlaybackService).startPlayback(
                eq(new PlaybackSource.Stream("http://stream.url")), eq(List.of("player-1")), isNull());

        ObjectNode body = mapper.createObjectNode();
        body.put("playbackState", "PLAYBACK_STATE_IDLE");

        service.handleEvent("playback", "playbackStatus", "groupId", "group-1", "hh-1", body);

        verify(sseEmitterService).sendToUser(eq(1L), eq("playback:failed"),
                eq(Map.of("groupId", "group-1", "error", "API error")));
        verify(notificationService).sendToUser(eq(1L), eq("Playback Lost"),
                eq("Music stopped unexpectedly and could not be restarted"));
    }

    @Test
    void handleEvent_ignoresPlayingState() {
        SonosEventService.ActiveRampContext ctx = new SonosEventService.ActiveRampContext(
                1L, "testuser", null, "CLASSIC_FM",
                new PlaybackSource.Stream("http://stream.url"),
                List.of("player-1"), true, null);

        service.registerRamp("group-1", ctx);

        ObjectNode body = mapper.createObjectNode();
        body.put("playbackState", "PLAYBACK_STATE_PLAYING");

        service.handleEvent("playback", "playbackStatus", "groupId", "group-1", "hh-1", body);

        // No recovery attempted
        verify(sonosPlaybackService, never()).startPlayback(any(), any(), any());
    }

    @Test
    void deregisterRamp_removesContext() {
        SonosEventService.ActiveRampContext ctx = new SonosEventService.ActiveRampContext(
                1L, "testuser", null, "CLASSIC_FM",
                new PlaybackSource.Stream("http://stream.url"),
                List.of("player-1"), true, null);

        service.registerRamp("group-1", ctx);
        assertThat(service.hasActiveRamp("group-1")).isTrue();

        service.deregisterRamp("group-1");
        assertThat(service.hasActiveRamp("group-1")).isFalse();
    }

    @Test
    void callbackBlocking_rejectsWhenBlocked() {
        assertThat(service.isCallbackBlocked()).isFalse();

        service.blockCallbacks(60);
        assertThat(service.isCallbackBlocked()).isTrue();

        service.clearChaos();
        assertThat(service.isCallbackBlocked()).isFalse();
    }

    @Test
    void isCallbackStale_returnsFalseForRecentCallback() {
        service.markCallbackReceived("group-1");
        assertThat(service.isCallbackStale("group-1")).isFalse();
    }

    @Test
    void isCallbackStale_returnsFalseForUnknownGroup() {
        assertThat(service.isCallbackStale("unknown")).isFalse();
    }

    // -- groupVolume events --

    @Test
    void handleEvent_acceptsGroupVolumeEvent() {
        service.registerRamp("group-1", ctx());
        ObjectNode body = mapper.createObjectNode();
        body.put("volume", 35);

        service.handleEvent("groupVolume", "groupVolume", "groupId", "group-1", "hh-1", body);

        // Volume events are observational only — they must never trigger a restart
        verifyNoInteractions(sonosPlaybackService);
    }

    @Test
    void handleEvent_toleratesGroupVolumeEventWithoutVolume() {
        service.registerRamp("group-1", ctx());

        service.handleEvent("groupVolume", "groupVolume", "groupId", "group-1", "hh-1",
                mapper.createObjectNode());

        verifyNoInteractions(sonosPlaybackService);
    }

    @Test
    void handleEvent_toleratesGroupVolumeEventWithNullBody() {
        service.registerRamp("group-1", ctx());

        service.handleEvent("groupVolume", "groupVolume", "groupId", "group-1", "hh-1", null);

        verifyNoInteractions(sonosPlaybackService);
    }

    @Test
    void handleEvent_ignoresUnhandledNamespace() {
        service.registerRamp("group-1", ctx());
        ObjectNode body = mapper.createObjectNode();
        body.put("playbackState", "PLAYBACK_STATE_PAUSED");

        service.handleEvent("playbackMetadata", "metadataStatus", "groupId", "group-1", "hh-1", body);

        verifyNoInteractions(sonosPlaybackService, sseEmitterService);
    }

    @Test
    void handleEvent_toleratesPlaybackEventWithNullBody() {
        service.registerRamp("group-1", ctx());

        service.handleEvent("playback", "playbackStatus", "groupId", "group-1", "hh-1", null);

        verifyNoInteractions(sonosPlaybackService);
    }

    // -- Ramp context lifecycle --

    @Test
    void deregisterRamp_isSafeForUnknownGroup() {
        assertThatNoException().isThrownBy(() -> service.deregisterRamp("never-registered"));
    }

    @Test
    void getAnyActiveConfig_returnsNullWhenNoRampsRegistered() {
        assertThat(service.getAnyActiveConfig()).isNull();
    }

    @Test
    void getAnyActiveConfig_returnsNullWhenRampsCarryNoConfig() {
        service.registerRamp("group-1", ctx());

        assertThat(service.getAnyActiveConfig()).isNull();
    }

    @Test
    void getAnyActiveConfig_returnsTheConfigOfARegisteredRamp() {
        // Sonos callbacks arrive without credentials — the ramp context supplies them
        PlaybackConfig config = PlaybackConfig.builder().sonosRefreshToken("token").build();
        service.registerRamp("group-1", new SonosEventService.ActiveRampContext(
                1L, "testuser", null, "CLASSIC_FM",
                new PlaybackSource.Stream("http://stream.url"),
                List.of("player-1"), true, config));

        assertThat(service.getAnyActiveConfig()).isSameAs(config);
    }

    private SonosEventService.ActiveRampContext ctx() {
        return new SonosEventService.ActiveRampContext(
                1L, "testuser", null, "CLASSIC_FM",
                new PlaybackSource.Stream("http://stream.url"),
                List.of("player-1"), true, null);
    }
}
