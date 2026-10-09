package org.gregochr.liminal.service;

import org.gregochr.liminal.model.PlaybackConfig;
import org.gregochr.sonos.LiminalSonosClient;
import org.gregochr.sonos.model.SonosCredentials;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.client.ResourceAccessException;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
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
}
