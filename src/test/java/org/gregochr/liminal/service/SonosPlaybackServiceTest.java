package org.gregochr.liminal.service;

import org.gregochr.liminal.model.PlaybackConfig;
import org.gregochr.liminal.model.PlaybackDevice;
import org.gregochr.sonos.LiminalSonosClient;
import org.gregochr.sonos.model.SonosCredentials;
import org.gregochr.sonos.model.SonosDevice;
import org.gregochr.sonos.model.SonosHousehold;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.client.ResourceAccessException;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Pins which client methods the status reads go through. The library's own {@code isPlaying}
 * and {@code getVolume} swallow every error into {@code false} / {@code 0}; routing back
 * through them would silently undo the whole fix, and nothing else would notice — every other
 * test mocks this service or the client behind it.
 */
@ExtendWith(MockitoExtension.class)
class SonosPlaybackServiceTest {

    // Distinct values, so a swapped refresh token / household id cannot pass
    private static final SonosCredentials CREDENTIALS = new SonosCredentials("refresh-abc", "hh-77");
    private static final List<String> DEVICES = List.of("player-3", "player-4");

    @Mock private LiminalSonosClient sonosClient;

    private SonosPlaybackService service;
    private PlaybackConfig config;

    @BeforeEach
    void setUp() {
        service = new SonosPlaybackService(sonosClient);
        config = PlaybackConfig.builder()
                .sonosRefreshToken("refresh-abc")
                .sonosHouseholdId("hh-77")
                .build();
    }

    @Test
    void isPlaying_readsThroughTheThrowingClientMethodWithTheConfigsCredentials() {
        when(sonosClient.isPlayingOrThrow(DEVICES, CREDENTIALS)).thenReturn(true);

        assertThat(service.isPlaying(DEVICES, config)).isTrue();

        verify(sonosClient, never()).isPlaying(DEVICES, CREDENTIALS);
    }

    @Test
    void isPlaying_reportsAnAnsweredNotPlayingAsFalse() {
        when(sonosClient.isPlayingOrThrow(DEVICES, CREDENTIALS)).thenReturn(false);

        assertThat(service.isPlaying(DEVICES, config)).isFalse();
    }

    @Test
    void isPlaying_aFailedReadPropagatesSoTheCircuitBreakerSeesIt() {
        ResourceAccessException failure = new ResourceAccessException("connection reset");
        when(sonosClient.isPlayingOrThrow(DEVICES, CREDENTIALS)).thenThrow(failure);

        assertThatThrownBy(() -> service.isPlaying(DEVICES, config)).isSameAs(failure);
    }

    @Test
    void getVolume_readsThroughTheThrowingClientMethodWithTheConfigsCredentials() {
        when(sonosClient.getVolumeOrThrow(DEVICES, CREDENTIALS)).thenReturn(37);

        assertThat(service.getVolume(DEVICES, config)).isEqualTo(37);

        verify(sonosClient, never()).getVolume(DEVICES, CREDENTIALS);
    }

    @Test
    void getVolume_aFailedReadPropagatesSoTheCircuitBreakerSeesIt() {
        ResourceAccessException failure = new ResourceAccessException("connection reset");
        when(sonosClient.getVolumeOrThrow(DEVICES, CREDENTIALS)).thenThrow(failure);

        assertThatThrownBy(() -> service.getVolume(DEVICES, config)).isSameAs(failure);
    }

    @Test
    void startPlayback_startsTheStreamOnTheGivenSpeakersWithTheConfigsCredentials() {
        service.startPlayback(new PlaybackSource.Stream("http://radio.example/stream"), DEVICES, config);

        verify(sonosClient).startStream("http://radio.example/stream", DEVICES, CREDENTIALS);
    }

    @Test
    void startPlayback_refusesAPlaylistWithoutCallingSonos() {
        PlaybackSource playlist = new PlaybackSource.Playlist("playlist-1");

        assertThatThrownBy(() -> service.startPlayback(playlist, DEVICES, config))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Sonos only supports Stream sources");

        verifyNoInteractions(sonosClient);
    }

    @Test
    void setVolumeAndPauseReachTheClient() {
        service.setVolume(DEVICES, 23, config);
        service.pause(DEVICES, config);

        verify(sonosClient).setVolume(DEVICES, 23, CREDENTIALS);
        verify(sonosClient).pause(DEVICES, CREDENTIALS);
    }

    @Test
    void getAvailableDevices_mapsEachSpeaker() {
        SonosDevice speaker = new SonosDevice("player-3", "Speaker", "Bedroom");
        when(sonosClient.getDevices(CREDENTIALS)).thenReturn(List.of(speaker));

        assertThat(service.getAvailableDevices(config))
                .extracting(PlaybackDevice::getId, PlaybackDevice::getName, PlaybackDevice::getRoom,
                        PlaybackDevice::getType, PlaybackDevice::isActive)
                .containsExactly(tuple("player-3", "Speaker", "Bedroom", "SONOS", false));
    }

    @Test
    void getHouseholds_mapsIdAndName() {
        when(sonosClient.getHouseholds(CREDENTIALS)).thenReturn(List.of(new SonosHousehold("hh-77", "Home")));

        assertThat(service.getHouseholds(config)).containsExactly(Map.of("id", "hh-77", "name", "Home"));
    }

    @Test
    void groupLookupsReturnWhatTheClientReports() {
        when(sonosClient.getLastGroupId(CREDENTIALS)).thenReturn("group-5");
        when(sonosClient.describeGroup("group-5")).thenReturn("Bedroom + Kitchen");

        assertThat(service.getLastGroupId(config)).isEqualTo("group-5");
        assertThat(service.describeGroup("group-5")).isEqualTo("Bedroom + Kitchen");
    }
}
