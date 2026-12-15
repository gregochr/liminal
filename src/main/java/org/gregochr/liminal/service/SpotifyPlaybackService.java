package org.gregochr.liminal.service;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import lombok.extern.slf4j.Slf4j;
import org.gregochr.liminal.properties.SpotifyProperties;
import org.gregochr.liminal.model.PlaybackConfig;
import org.gregochr.liminal.model.PlaybackDevice;
import org.gregochr.liminal.repository.PlaybackConfigRepository;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestTemplate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Spotify playback on a user's Spotify Connect device. */
@Service
@Slf4j
public class SpotifyPlaybackService implements PlaybackService {

    private static final String API_BASE = "https://api.spotify.com/v1";
    private static final String TOKEN_URL = "https://accounts.spotify.com/api/token";

    private final RestTemplate restTemplate;
    private final SpotifyProperties properties;
    private final PlaybackConfigRepository configRepository;

    // Per-refresh-token access token cache — eliminates mutable singleton state
    private record CachedToken(String accessToken, Instant expiry) {}

    private final Map<String, CachedToken> tokenCache = new ConcurrentHashMap<>();

    /** Creates the service with the HTTP client, the Spotify settings and the settings store. */
    public SpotifyPlaybackService(RestTemplate restTemplate,
                                  SpotifyProperties properties,
                                  PlaybackConfigRepository configRepository) {
        this.restTemplate = restTemplate;
        this.properties = properties;
        this.configRepository = configRepository;
    }

    @Override
    @Retry(name = "spotify")
    @CircuitBreaker(name = "spotify")
    public void startPlayback(PlaybackSource source, List<String> deviceIds, PlaybackConfig config) {
        if (!(source instanceof PlaybackSource.Playlist playlist)) {
            throw new IllegalArgumentException("Spotify playback only supports Playlist sources");
        }
        if (deviceIds.isEmpty()) {
            throw new IllegalArgumentException("Spotify requires exactly one device");
        }

        String deviceId = deviceIds.get(0);
        HttpHeaders headers = authHeaders(config.getSpotifyRefreshToken());
        headers.setContentType(MediaType.APPLICATION_JSON);

        Map<String, Object> body = Map.of(
                "context_uri", "spotify:playlist:" + playlist.id()
        );

        HttpEntity<Map<String, Object>> request = new HttpEntity<>(body, headers);
        restTemplate.exchange(
                API_BASE + "/me/player/play?device_id={deviceId}",
                HttpMethod.PUT, request, Void.class, deviceId);
    }

    @Override
    @Retry(name = "spotify")
    @CircuitBreaker(name = "spotify")
    public void setVolume(List<String> deviceIds, int volume, PlaybackConfig config) {
        if (deviceIds.isEmpty()) {
            return;
        }
        String deviceId = deviceIds.get(0);

        HttpEntity<Void> request = new HttpEntity<>(authHeaders(config.getSpotifyRefreshToken()));
        restTemplate.exchange(
                API_BASE + "/me/player/volume?volume_percent={volume}&device_id={deviceId}",
                HttpMethod.PUT, request, Void.class, volume, deviceId);
    }

    @Override
    @Retry(name = "spotify")
    @CircuitBreaker(name = "spotify")
    public int getVolume(List<String> deviceIds, PlaybackConfig config) {
        HttpEntity<Void> request = new HttpEntity<>(authHeaders(config.getSpotifyRefreshToken()));
        ResponseEntity<JsonNode> response = restTemplate.exchange(
                API_BASE + "/me/player",
                HttpMethod.GET, request, JsonNode.class);

        JsonNode body = response.getBody();
        if (body != null && body.has("device") && body.get("device").has("volume_percent")) {
            return body.get("device").get("volume_percent").asInt();
        }
        return 0;
    }

    /**
     * Throws if Spotify could not be asked. This used to catch everything and return
     * {@code false}, which made a failed check look like a speaker that had stopped — see
     * {@link PlaybackService#isPlaying}. An empty body is Spotify's answer for "no active
     * device" and stays {@code false}.
     */
    @Override
    @Retry(name = "spotify")
    @CircuitBreaker(name = "spotify")
    public boolean isPlaying(List<String> deviceIds, PlaybackConfig config) {
        HttpEntity<Void> request = new HttpEntity<>(authHeaders(config.getSpotifyRefreshToken()));
        ResponseEntity<JsonNode> response = restTemplate.exchange(
                API_BASE + "/me/player",
                HttpMethod.GET, request, JsonNode.class);

        JsonNode body = response.getBody();
        return body != null && body.path("is_playing").asBoolean(false);
    }

    @Override
    @Retry(name = "spotify")
    @CircuitBreaker(name = "spotify")
    public void pause(List<String> deviceIds, PlaybackConfig config) {
        if (deviceIds.isEmpty()) {
            return;
        }
        String deviceId = deviceIds.get(0);

        HttpEntity<Void> request = new HttpEntity<>(authHeaders(config.getSpotifyRefreshToken()));
        restTemplate.exchange(
                API_BASE + "/me/player/pause?device_id={deviceId}",
                HttpMethod.PUT, request, Void.class, deviceId);
    }

    @Override
    @Retry(name = "spotify")
    @CircuitBreaker(name = "spotify")
    public List<PlaybackDevice> getAvailableDevices(PlaybackConfig config) {
        HttpEntity<Void> request = new HttpEntity<>(authHeaders(config.getSpotifyRefreshToken()));
        ResponseEntity<JsonNode> response = restTemplate.exchange(
                API_BASE + "/me/player/devices",
                HttpMethod.GET, request, JsonNode.class);

        List<PlaybackDevice> devices = new ArrayList<>();
        JsonNode body = response.getBody();
        if (body != null && body.has("devices")) {
            for (JsonNode device : body.get("devices")) {
                devices.add(PlaybackDevice.builder()
                        .id(device.get("id").asText())
                        .name(device.get("name").asText())
                        .room(device.get("type").asText())
                        .type("SPOTIFY")
                        .active(device.get("is_active").asBoolean())
                        .build());
            }
        }
        return devices;
    }

    // -- Token management --

    void ensureValidToken(String refreshToken) {
        if (refreshToken == null) {
            throw new IllegalStateException("Spotify refresh token not configured — complete OAuth flow first");
        }
        CachedToken cached = tokenCache.get(refreshToken);
        if (cached != null && Instant.now().isBefore(cached.expiry())) {
            return;
        }
        refreshAccessToken(refreshToken);
    }

    void refreshAccessToken(String refreshToken) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_FORM_URLENCODED);
        headers.setBasicAuth(properties.getClientId(), properties.getClientSecret());

        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "refresh_token");
        form.add("refresh_token", refreshToken);

        HttpEntity<MultiValueMap<String, String>> request = new HttpEntity<>(form, headers);
        ResponseEntity<JsonNode> response = restTemplate.postForEntity(TOKEN_URL, request, JsonNode.class);

        JsonNode body = response.getBody();
        if (body == null) {
            throw new IllegalStateException("Empty response from Spotify token endpoint");
        }

        String accessToken = body.get("access_token").asText();
        int expiresIn = body.get("expires_in").asInt();
        Instant expiry = Instant.now().plusSeconds(expiresIn - 60);
        tokenCache.put(refreshToken, new CachedToken(accessToken, expiry));

        log.info("Spotify access token refreshed, expires in {} seconds", expiresIn);
    }

    // -- Internal helpers --

    private HttpHeaders authHeaders(String refreshToken) {
        ensureValidToken(refreshToken);
        CachedToken cached = tokenCache.get(refreshToken);
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(cached.accessToken());
        return headers;
    }

}
