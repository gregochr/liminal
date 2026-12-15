package org.gregochr.liminal.controller;

import org.gregochr.liminal.model.PlaybackConfig;
import org.gregochr.liminal.model.PlaybackDevice;
import org.gregochr.liminal.model.User;
import org.gregochr.liminal.service.PlaybackConfigService;
import org.gregochr.liminal.service.PlaybackSource;
import org.gregochr.liminal.service.SonosPlaybackService;
import org.gregochr.liminal.service.SpotifyPlaybackService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PlaybackConfigControllerTest {

    @Mock private PlaybackConfigService configService;
    @Mock private SonosPlaybackService sonosPlaybackService;
    @Mock private SpotifyPlaybackService spotifyPlaybackService;

    private PlaybackConfigController controller;

    @BeforeEach
    void setUp() {
        controller = new PlaybackConfigController(configService, sonosPlaybackService, spotifyPlaybackService) {
            @Override
            Long resolveCurrentUserId() {
                return 1L;
            }
        };
    }

    @Test
    void toggleSonos_delegatesToService() {
        PlaybackConfig config = buildConfig();
        when(configService.toggleSonos(eq(1L), eq(false))).thenReturn(config);

        PlaybackConfig result = controller.toggleSonos(Map.of("enabled", false));

        assertThat(result).isSameAs(config);
    }

    @Test
    void toggleSpotify_returns200OnSuccess() {
        PlaybackConfig config = buildConfig();
        when(configService.toggleSpotify(eq(1L), eq(true))).thenReturn(config);

        ResponseEntity<?> response = controller.toggleSpotify(Map.of("enabled", true));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void toggleSpotify_returns409WhenNotConnected() {
        when(configService.toggleSpotify(eq(1L), eq(true)))
                .thenThrow(new IllegalStateException("OAuth not completed"));

        ResponseEntity<?> response = controller.toggleSpotify(Map.of("enabled", true));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    void getDevices_returnsDeviceList() {
        List<PlaybackDevice> devices = List.of(
                PlaybackDevice.builder().id("s1").name("Sonos").type("SONOS").build());
        when(configService.getAvailableDevices(eq(1L))).thenReturn(devices);

        List<PlaybackDevice> result = controller.getDevices();

        assertThat(result).hasSize(1);
    }

    @Test
    void getHouseholds_delegatesToService() {
        List<Map<String, String>> households = List.of(Map.of("id", "hh1", "name", "Home"));
        when(configService.getHouseholds(1L)).thenReturn(households);

        List<Map<String, String>> result = controller.getHouseholds();

        assertThat(result).isEqualTo(households);
    }

    @Test
    void setHousehold_delegatesToService() {
        PlaybackConfig config = buildConfig();
        config.setSonosHouseholdId("hh-123");
        when(configService.setHousehold(eq(1L), eq("hh-123"), isNull())).thenReturn(config);

        PlaybackConfig result = controller.setHousehold(Map.of("householdId", "hh-123"));

        assertThat(result.getSonosHouseholdId()).isEqualTo("hh-123");
    }

    // -- Test playback endpoints --

    @Test
    void testPlayback_returnsBadRequestWhenNoDeviceId() {
        ResponseEntity<?> response = controller.testPlayback(Map.of("type", "CLASSIC_FM"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void testPlayback_callsSonosForClassicFm() {
        PlaybackConfig config = buildConfig();
        config.setSonosRefreshToken("refresh-tok");
        config.setSonosHouseholdId("hh-1");
        when(configService.getConfig(1L)).thenReturn(config);

        ResponseEntity<?> response = controller.testPlayback(Map.of(
                "type", "CLASSIC_FM",
                "deviceId", "player-1",
                "streamId", "classicfm",
                "volume", 25
        ));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        verify(sonosPlaybackService).startPlayback(
                eq(new PlaybackSource.Stream("http://media-ice.musicradio.com/ClassicFMMP3")),
                eq(List.of("player-1")), eq(config));
        verify(sonosPlaybackService).setVolume(eq(List.of("player-1")), eq(25), eq(config));
    }

    @Test
    void testPlayback_callsSpotifyForSpotifyType() {
        PlaybackConfig config = buildConfig();
        when(configService.getConfig(1L)).thenReturn(config);

        controller.testPlayback(Map.of(
                "type", "SPOTIFY",
                "deviceId", "echo-1",
                "volume", 50
        ));

        // No playlistId in the body, so the resolved source carries a null playlist id
        verify(spotifyPlaybackService).startPlayback(
                eq(new PlaybackSource.Playlist(null)), eq(List.of("echo-1")), eq(config));
        verify(spotifyPlaybackService).setVolume(eq(List.of("echo-1")), eq(50), eq(config));
    }

    @Test
    void testVolume_returnsBadRequestWhenNoDeviceId() {
        ResponseEntity<?> response = controller.testVolume(Map.of("volume", 30));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void testVolume_callsSonosSetVolume() {
        PlaybackConfig config = buildConfig();
        when(configService.getConfig(1L)).thenReturn(config);

        ResponseEntity<?> response = controller.testVolume(Map.of(
                "deviceId", "player-1",
                "deviceType", "SONOS",
                "volume", 60
        ));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        verify(sonosPlaybackService).setVolume(eq(List.of("player-1")), eq(60), eq(config));
    }

    @Test
    void testPause_returnsBadRequestWhenNoDeviceId() {
        ResponseEntity<?> response = controller.testPause(Map.of("deviceType", "SONOS"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void testPause_callsSonosPause() {
        PlaybackConfig config = buildConfig();
        when(configService.getConfig(1L)).thenReturn(config);

        ResponseEntity<?> response = controller.testPause(Map.of(
                "deviceId", "player-1",
                "deviceType", "SONOS"
        ));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        verify(sonosPlaybackService).pause(eq(List.of("player-1")), eq(config));
    }

    // -- Multi-device (deviceIds array) --

    @Test
    void testPlayback_acceptsDeviceIdsArray() {
        PlaybackConfig config = buildConfig();
        config.setSonosRefreshToken("tok");
        when(configService.getConfig(1L)).thenReturn(config);

        ResponseEntity<?> response = controller.testPlayback(Map.of(
                "type", "CLASSIC_FM",
                "deviceIds", List.of("player-1", "player-2"),
                "streamId", "classicfm",
                "volume", 20
        ));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        verify(sonosPlaybackService).startPlayback(
                eq(new PlaybackSource.Stream("http://media-ice.musicradio.com/ClassicFMMP3")),
                eq(List.of("player-1", "player-2")), eq(config));
        verify(sonosPlaybackService).setVolume(eq(List.of("player-1", "player-2")), eq(20), eq(config));
    }

    @Test
    void testVolume_acceptsDeviceIdsArray() {
        PlaybackConfig config = buildConfig();
        when(configService.getConfig(1L)).thenReturn(config);

        ResponseEntity<?> response = controller.testVolume(Map.of(
                "deviceIds", List.of("player-1", "player-2"),
                "deviceType", "SONOS",
                "volume", 40
        ));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        verify(sonosPlaybackService).setVolume(eq(List.of("player-1", "player-2")), eq(40), eq(config));
    }

    @Test
    void testPause_acceptsDeviceIdsArray() {
        PlaybackConfig config = buildConfig();
        when(configService.getConfig(1L)).thenReturn(config);

        ResponseEntity<?> response = controller.testPause(Map.of(
                "deviceIds", List.of("player-1", "player-2"),
                "deviceType", "SONOS"
        ));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        verify(sonosPlaybackService).pause(eq(List.of("player-1", "player-2")), eq(config));
    }

    // -- Helpers --

    private PlaybackConfig buildConfig() {
        return PlaybackConfig.builder()
                .id(21L)
                .user(User.builder().id(1L).build())
                .sonosEnabled(true)
                .build();
    }
}
