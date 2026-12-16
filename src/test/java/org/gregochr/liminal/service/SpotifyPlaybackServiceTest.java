package org.gregochr.liminal.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.gregochr.liminal.properties.SpotifyProperties;
import org.gregochr.liminal.model.PlaybackConfig;
import org.gregochr.liminal.model.PlaybackDevice;
import org.gregochr.liminal.repository.PlaybackConfigRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestTemplate;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SpotifyPlaybackServiceTest {

    private static final String API_BASE = "https://api.spotify.com/v1";
    private static final String TOKEN_URL = "https://accounts.spotify.com/api/token";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Mock
    private RestTemplate restTemplate;

    @Mock
    private PlaybackConfigRepository configRepository;

    private SpotifyProperties properties;
    private SpotifyPlaybackService service;
    private PlaybackConfig config;

    @BeforeEach
    void setUp() {
        properties = new SpotifyProperties();
        properties.setClientId("test-client-id");
        properties.setClientSecret("test-client-secret");
        service = new SpotifyPlaybackService(restTemplate, properties, configRepository);
        config = PlaybackConfig.builder()
                .spotifyRefreshToken("test-refresh-token")
                .build();
    }

    // -- Token management --

    @Test
    void ensureValidToken_refreshesWhenExpired() {
        stubTokenRefresh();

        service.ensureValidToken("test-refresh-token");

        @SuppressWarnings("unchecked")
        ArgumentCaptor<HttpEntity<MultiValueMap<String, String>>> captor = ArgumentCaptor.forClass(HttpEntity.class);
        verify(restTemplate).postForEntity(eq(TOKEN_URL), captor.capture(), eq(JsonNode.class));

        HttpEntity<MultiValueMap<String, String>> request = captor.getValue();
        assertThat(request.getBody()).containsEntry("grant_type", List.of("refresh_token"));
        assertThat(request.getBody()).containsEntry("refresh_token", List.of("test-refresh-token"));
        assertThat(request.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_FORM_URLENCODED);
        assertThat(request.getHeaders().get(HttpHeaders.AUTHORIZATION))
                .singleElement().asString().startsWith("Basic ");
    }

    @Test
    void ensureValidToken_skipsRefreshWhenValid() {
        stubTokenRefresh();
        service.ensureValidToken("test-refresh-token");

        service.ensureValidToken("test-refresh-token");

        verify(restTemplate, times(1)).postForEntity(eq(TOKEN_URL), any(HttpEntity.class), eq(JsonNode.class));
    }

    @Test
    void ensureValidToken_throwsWhenNoRefreshToken() {
        assertThatThrownBy(() -> service.ensureValidToken(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("refresh token not configured");
    }

    @Test
    void refreshAccessToken_throwsOnEmptyResponse() {
        when(restTemplate.postForEntity(eq(TOKEN_URL), any(HttpEntity.class), eq(JsonNode.class)))
                .thenReturn(ResponseEntity.ok(null));

        assertThatThrownBy(() -> service.refreshAccessToken("test-refresh-token"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Empty response");
    }

    // -- Playback --

    @Test
    void startPlayback_sendsPlaylistUri() {
        stubTokenRefresh();
        service.ensureValidToken("test-refresh-token");

        service.startPlayback(new PlaybackSource.Playlist("abc123"), List.of("device-1"), config);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<HttpEntity<Map<String, Object>>> captor = ArgumentCaptor.forClass(HttpEntity.class);
        verify(restTemplate).exchange(
                contains("/me/player/play"),
                eq(HttpMethod.PUT), captor.capture(), eq(Void.class), eq("device-1"));

        assertThat(captor.getValue().getBody())
                .containsEntry("context_uri", "spotify:playlist:abc123");
        assertThat(captor.getValue().getHeaders().get(HttpHeaders.AUTHORIZATION))
                .containsExactly("Bearer test-access-token");
    }

    @Test
    void startPlayback_rejectsStreamSource() {
        assertThatThrownBy(() ->
                service.startPlayback(new PlaybackSource.Stream("url"), List.of("device-1"), config))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Playlist sources");
    }

    @Test
    void startPlayback_rejectsEmptyDeviceList() {
        assertThatThrownBy(() ->
                service.startPlayback(new PlaybackSource.Playlist("id"), List.of(), config))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("exactly one device");
    }

    // -- Volume --

    @Test
    void setVolume_sendsCorrectValue() {
        stubTokenRefresh();
        service.ensureValidToken("test-refresh-token");

        service.setVolume(List.of("device-1"), 75, config);

        verify(restTemplate).exchange(
                contains("/me/player/volume"),
                eq(HttpMethod.PUT), any(), eq(Void.class), eq(75), eq("device-1"));
    }

    @Test
    void setVolume_noopWhenEmptyDeviceList() {
        service.setVolume(List.of(), 50, config);

        verifyNoMoreInteractions(restTemplate);
    }

    // -- getVolume --

    @Test
    void getVolume_returnsCurrentVolume() {
        stubTokenRefresh();
        service.ensureValidToken("test-refresh-token");

        ObjectNode playerBody = MAPPER.createObjectNode();
        ObjectNode device = playerBody.putObject("device");
        device.put("volume_percent", 42);

        when(restTemplate.exchange(
                eq(API_BASE + "/me/player"),
                eq(HttpMethod.GET), any(), eq(JsonNode.class)))
                .thenReturn(ResponseEntity.ok(playerBody));

        int volume = service.getVolume(List.of("device-1"), config);

        assertThat(volume).isEqualTo(42);
    }

    @Test
    void getVolume_returnsZeroWhenNoDevice() {
        stubTokenRefresh();
        service.ensureValidToken("test-refresh-token");

        when(restTemplate.exchange(
                eq(API_BASE + "/me/player"),
                eq(HttpMethod.GET), any(), eq(JsonNode.class)))
                .thenReturn(ResponseEntity.ok(MAPPER.createObjectNode()));

        int volume = service.getVolume(List.of("device-1"), config);

        assertThat(volume).isEqualTo(0);
    }

    // -- isPlaying: false means "answered, not playing"; a failed check throws --

    @Test
    void isPlaying_trueWhenSpotifyReportsPlaying() {
        stubTokenRefresh();
        service.ensureValidToken("test-refresh-token");
        ObjectNode playerBody = MAPPER.createObjectNode();
        playerBody.put("is_playing", true);
        when(restTemplate.exchange(
                eq(API_BASE + "/me/player"),
                eq(HttpMethod.GET), any(), eq(JsonNode.class)))
                .thenReturn(ResponseEntity.ok(playerBody));

        assertThat(service.isPlaying(List.of("device-1"), config)).isTrue();
    }

    @Test
    void isPlaying_falseWhenSpotifyReportsPaused() {
        stubTokenRefresh();
        service.ensureValidToken("test-refresh-token");
        ObjectNode playerBody = MAPPER.createObjectNode();
        playerBody.put("is_playing", false);
        when(restTemplate.exchange(
                eq(API_BASE + "/me/player"),
                eq(HttpMethod.GET), any(), eq(JsonNode.class)))
                .thenReturn(ResponseEntity.ok(playerBody));

        assertThat(service.isPlaying(List.of("device-1"), config)).isFalse();
    }

    @Test
    void isPlaying_falseWhenSpotifyHasNoActiveDevice() {
        // Spotify answers 204 with no body when nothing is active: an answer, not a failure
        stubTokenRefresh();
        service.ensureValidToken("test-refresh-token");
        when(restTemplate.exchange(
                eq(API_BASE + "/me/player"),
                eq(HttpMethod.GET), any(), eq(JsonNode.class)))
                .thenReturn(ResponseEntity.noContent().build());

        assertThat(service.isPlaying(List.of("device-1"), config)).isFalse();
    }

    @Test
    void isPlaying_throwsWhenSpotifyCannotBeAsked() {
        // Used to be swallowed into false, which a caller reads as "the music stopped"
        stubTokenRefresh();
        service.ensureValidToken("test-refresh-token");
        when(restTemplate.exchange(
                eq(API_BASE + "/me/player"),
                eq(HttpMethod.GET), any(), eq(JsonNode.class)))
                .thenThrow(new org.springframework.web.client.ResourceAccessException("timed out"));

        assertThatThrownBy(() -> service.isPlaying(List.of("device-1"), config))
                .isInstanceOf(org.springframework.web.client.ResourceAccessException.class);
    }

    // -- Pause --

    @Test
    void pause_sendsRequest() {
        stubTokenRefresh();
        service.ensureValidToken("test-refresh-token");

        service.pause(List.of("device-1"), config);

        verify(restTemplate).exchange(
                contains("/me/player/pause"),
                eq(HttpMethod.PUT), any(), eq(Void.class), eq("device-1"));
    }

    @Test
    void pause_noopWhenEmptyDeviceList() {
        service.pause(List.of(), config);

        verifyNoMoreInteractions(restTemplate);
    }

    // -- Device listing --

    @Test
    void getAvailableDevices_parsesResponse() {
        stubTokenRefresh();
        service.ensureValidToken("test-refresh-token");

        ObjectNode body = MAPPER.createObjectNode();
        var devices = body.putArray("devices");
        ObjectNode device = devices.addObject();
        device.put("id", "device-1");
        device.put("name", "Echo Dot");
        device.put("type", "Speaker");
        device.put("is_active", true);

        when(restTemplate.exchange(
                eq(API_BASE + "/me/player/devices"),
                eq(HttpMethod.GET), any(), eq(JsonNode.class)))
                .thenReturn(ResponseEntity.ok(body));

        List<PlaybackDevice> result = service.getAvailableDevices(config);

        assertThat(result).hasSize(1);
        assertThat(result.get(0).getId()).isEqualTo("device-1");
        assertThat(result.get(0).getName()).isEqualTo("Echo Dot");
        assertThat(result.get(0).getRoom()).isEqualTo("Speaker");
        assertThat(result.get(0).getType()).isEqualTo("SPOTIFY");
        assertThat(result.get(0).isActive()).isTrue();
    }

    @Test
    void getAvailableDevices_returnsEmptyOnNullBody() {
        stubTokenRefresh();
        service.ensureValidToken("test-refresh-token");

        when(restTemplate.exchange(
                eq(API_BASE + "/me/player/devices"),
                eq(HttpMethod.GET), any(), eq(JsonNode.class)))
                .thenReturn(ResponseEntity.ok(null));

        List<PlaybackDevice> result = service.getAvailableDevices(config);

        assertThat(result).isEmpty();
    }

    // -- Helpers --

    private void stubTokenRefresh() {
        ObjectNode tokenBody = MAPPER.createObjectNode();
        tokenBody.put("access_token", "test-access-token");
        tokenBody.put("expires_in", 3600);

        when(restTemplate.postForEntity(eq(TOKEN_URL), any(HttpEntity.class), eq(JsonNode.class)))
                .thenReturn(ResponseEntity.ok(tokenBody));
    }
}
