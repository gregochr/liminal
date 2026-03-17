package org.gregochr.liminal.service;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.extern.slf4j.Slf4j;
import org.gregochr.liminal.config.SpotifyProperties;
import org.gregochr.liminal.model.PlaybackDevice;
import org.gregochr.liminal.repository.PlaybackConfigRepository;
import org.springframework.http.*;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestTemplate;

import java.time.Instant;
import java.util.*;

@Service
@Slf4j
public class SpotifyPlaybackService implements PlaybackService {

    private static final String API_BASE = "https://api.spotify.com/v1";
    private static final String TOKEN_URL = "https://accounts.spotify.com/api/token";
    private static final int MAX_RETRIES = 3;

    private final RestTemplate restTemplate;
    private final SpotifyProperties properties;
    private final PlaybackConfigRepository configRepository;

    private String accessToken;
    private Instant tokenExpiry = Instant.MIN;
    private String refreshToken;

    public SpotifyPlaybackService(RestTemplate restTemplate,
                                  SpotifyProperties properties,
                                  PlaybackConfigRepository configRepository) {
        this.restTemplate = restTemplate;
        this.properties = properties;
        this.configRepository = configRepository;
    }

    @Override
    public void startPlayback(PlaybackSource source, List<String> deviceIds) {
        if (!(source instanceof PlaybackSource.Playlist playlist)) {
            throw new IllegalArgumentException("Spotify playback only supports Playlist sources");
        }
        if (deviceIds.isEmpty()) {
            throw new IllegalArgumentException("Spotify requires exactly one device");
        }

        String deviceId = deviceIds.get(0);

        executeWithRetry(() -> {
            HttpHeaders headers = authHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);

            Map<String, Object> body = Map.of(
                    "context_uri", "spotify:playlist:" + playlist.id()
            );

            HttpEntity<Map<String, Object>> request = new HttpEntity<>(body, headers);
            restTemplate.exchange(
                    API_BASE + "/me/player/play?device_id={deviceId}",
                    HttpMethod.PUT, request, Void.class, deviceId);
        });
    }

    @Override
    public void setVolume(List<String> deviceIds, int volume) {
        if (deviceIds.isEmpty()) {
            return;
        }
        String deviceId = deviceIds.get(0);

        executeWithRetry(() -> {
            HttpEntity<Void> request = new HttpEntity<>(authHeaders());
            restTemplate.exchange(
                    API_BASE + "/me/player/volume?volume_percent={volume}&device_id={deviceId}",
                    HttpMethod.PUT, request, Void.class, volume, deviceId);
        });
    }

    @Override
    public int getVolume(List<String> deviceIds) {
        HttpEntity<Void> request = new HttpEntity<>(authHeaders());
        ResponseEntity<JsonNode> response = restTemplate.exchange(
                API_BASE + "/me/player",
                HttpMethod.GET, request, JsonNode.class);

        JsonNode body = response.getBody();
        if (body != null && body.has("device") && body.get("device").has("volume_percent")) {
            return body.get("device").get("volume_percent").asInt();
        }
        return 0;
    }

    @Override
    public boolean isPlaying(List<String> deviceIds) {
        try {
            HttpEntity<Void> request = new HttpEntity<>(authHeaders());
            ResponseEntity<JsonNode> response = restTemplate.exchange(
                    API_BASE + "/me/player",
                    HttpMethod.GET, request, JsonNode.class);

            JsonNode body = response.getBody();
            if (body != null) {
                return body.path("is_playing").asBoolean(false);
            }
        } catch (Exception e) {
            // Can't determine — assume not playing
        }
        return false;
    }

    @Override
    public void pause(List<String> deviceIds) {
        if (deviceIds.isEmpty()) {
            return;
        }
        String deviceId = deviceIds.get(0);

        executeWithRetry(() -> {
            HttpEntity<Void> request = new HttpEntity<>(authHeaders());
            restTemplate.exchange(
                    API_BASE + "/me/player/pause?device_id={deviceId}",
                    HttpMethod.PUT, request, Void.class, deviceId);
        });
    }

    @Override
    public List<PlaybackDevice> getAvailableDevices() {
        HttpEntity<Void> request = new HttpEntity<>(authHeaders());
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

    public void setRefreshToken(String refreshToken) {
        this.refreshToken = refreshToken;
    }

    void ensureValidToken() {
        if (accessToken != null && Instant.now().isBefore(tokenExpiry)) {
            return;
        }
        if (refreshToken == null) {
            throw new IllegalStateException("Spotify refresh token not configured — complete OAuth flow first");
        }
        refreshAccessToken();
    }

    void refreshAccessToken() {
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

        this.accessToken = body.get("access_token").asText();
        int expiresIn = body.get("expires_in").asInt();
        this.tokenExpiry = Instant.now().plusSeconds(expiresIn - 60);

        log.info("Spotify access token refreshed, expires in {} seconds", expiresIn);
    }

    // -- Internal helpers --

    private HttpHeaders authHeaders() {
        ensureValidToken();
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(accessToken);
        return headers;
    }

    void executeWithRetry(Runnable action) {
        int attempt = 0;
        while (true) {
            try {
                action.run();
                return;
            } catch (Exception e) {
                attempt++;
                if (attempt >= MAX_RETRIES) {
                    throw e;
                }
                long delay = (long) Math.pow(2, attempt) * 500;
                log.warn("Spotify API call failed (attempt {}/{}), retrying in {}ms: {}",
                        attempt, MAX_RETRIES, delay, e.getMessage());
                try {
                    Thread.sleep(delay);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw new RuntimeException("Retry interrupted", ie);
                }
            }
        }
    }
}
