package org.gregochr.liminal.service;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.extern.slf4j.Slf4j;
import org.gregochr.liminal.config.SonosProperties;
import org.gregochr.liminal.model.PlaybackDevice;
import org.springframework.http.*;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestTemplate;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

@Service
@Slf4j
public class SonosPlaybackService implements PlaybackService {

    private static final String API_BASE = "https://api.ws.sonos.com/control/api/v1";
    private static final String TOKEN_URL = "https://api.sonos.com/login/v3/oauth/access";
    private static final int MAX_RETRIES = 3;

    private final RestTemplate restTemplate;
    private final SonosProperties properties;

    private String accessToken;
    private Instant tokenExpiry = Instant.MIN;
    private String refreshToken;
    private String householdId;
    private String lastGroupId;
    private final Map<String, String> deviceNameCache = new ConcurrentHashMap<>();

    public SonosPlaybackService(RestTemplate restTemplate, SonosProperties properties) {
        this.restTemplate = restTemplate;
        this.properties = properties;
    }

    @Override
    public void startPlayback(PlaybackSource source, List<String> deviceIds) {
        if (!(source instanceof PlaybackSource.Stream stream)) {
            throw new IllegalArgumentException("Sonos playback only supports Stream sources");
        }

        String hhId = resolveHouseholdId();
        String groupId = ensureGrouped(deviceIds);
        this.lastGroupId = groupId;
        log.info("Starting playback: stream={}, devices=[{}], groupId={}", stream.url(), describeDevices(deviceIds), groupId);

        executeWithRetry(() -> {
            // Step 1: Create a playback session
            HttpHeaders sessionHeaders = authHeaders();
            sessionHeaders.setContentType(MediaType.APPLICATION_JSON);

            Map<String, Object> sessionBody = new LinkedHashMap<>();
            sessionBody.put("appId", "dev.chrisjgregory.liminal");
            sessionBody.put("appContext", "liminal-wake");

            HttpEntity<Map<String, Object>> sessionRequest = new HttpEntity<>(sessionBody, sessionHeaders);
            ResponseEntity<JsonNode> sessionResponse = restTemplate.postForEntity(
                    API_BASE + "/groups/{groupId}/playbackSession",
                    sessionRequest, JsonNode.class, groupId);

            JsonNode sessionNode = sessionResponse.getBody();
            if (sessionNode == null || !sessionNode.has("sessionId")) {
                throw new IllegalStateException("Failed to create Sonos playback session");
            }
            String sessionId = sessionNode.get("sessionId").asText();
            log.info("Playback session created: {} for group {}", sessionId, groupId);

            // Step 2: Load stream URL on the session
            HttpHeaders streamHeaders = authHeaders();
            streamHeaders.setContentType(MediaType.APPLICATION_JSON);

            Map<String, Object> streamBody = new LinkedHashMap<>();
            streamBody.put("streamUrl", stream.url());
            streamBody.put("playOnCompletion", true);

            HttpEntity<Map<String, Object>> streamRequest = new HttpEntity<>(streamBody, streamHeaders);
            restTemplate.postForEntity(
                    API_BASE + "/playbackSessions/{sessionId}/playbackSession/loadStreamUrl",
                    streamRequest, Void.class, sessionId);
            log.info("loadStreamUrl sent to session {} for group {}", sessionId, groupId);
        });
    }

    @Override
    public void setVolume(List<String> deviceIds, int volume) {
        String hhId = resolveHouseholdId();

        for (String groupId : resolveGroupIds(deviceIds)) {
            executeWithRetry(() -> {
                HttpHeaders headers = authHeaders();
                headers.setContentType(MediaType.APPLICATION_JSON);

                Map<String, Integer> body = Map.of("volume", volume);
                HttpEntity<Map<String, Integer>> request = new HttpEntity<>(body, headers);

                restTemplate.postForEntity(
                        API_BASE + "/groups/{groupId}/groupVolume",
                        request, Void.class, groupId);
            });
        }
    }

    @Override
    public int getVolume(List<String> deviceIds) {
        List<String> groupIds = resolveGroupIds(deviceIds);
        if (groupIds.isEmpty()) {
            return 0;
        }
        String groupId = groupIds.get(0);
        HttpEntity<Void> request = new HttpEntity<>(authHeaders());
        ResponseEntity<JsonNode> response = restTemplate.exchange(
                API_BASE + "/groups/{groupId}/groupVolume",
                HttpMethod.GET, request, JsonNode.class, groupId);

        JsonNode body = response.getBody();
        if (body != null && body.has("volume")) {
            int volume = body.get("volume").asInt();
            log.info("Current group volume: {}% for group {}", volume, groupId);
            return volume;
        }
        log.warn("Could not read volume for group {} — defaulting to 0", groupId);
        return 0;
    }

    @Override
    public boolean isPlaying(List<String> deviceIds) {
        List<String> groupIds = resolveGroupIds(deviceIds);
        if (groupIds.isEmpty()) return false;

        String groupId = groupIds.get(0);
        try {
            HttpEntity<Void> request = new HttpEntity<>(authHeaders());
            ResponseEntity<JsonNode> response = restTemplate.exchange(
                    API_BASE + "/groups/{groupId}/playback",
                    HttpMethod.GET, request, JsonNode.class, groupId);

            JsonNode body = response.getBody();
            if (body != null) {
                String state = body.path("playbackState").asText("");
                return "PLAYBACK_STATE_PLAYING".equals(state) || "PLAYBACK_STATE_BUFFERING".equals(state);
            }
        } catch (Exception e) {
            log.debug("Could not check playback state for group {}: {}", groupId, e.getMessage());
        }
        return false;
    }

    @Override
    public void pause(List<String> deviceIds) {
        String hhId = resolveHouseholdId();

        for (String groupId : resolveGroupIds(deviceIds)) {
            executeWithRetry(() -> {
                HttpEntity<Void> request = new HttpEntity<>(authHeaders());
                restTemplate.postForEntity(
                        API_BASE + "/groups/{groupId}/playback/pause",
                        request, Void.class, groupId);
            });
        }
    }

    @Override
    public List<PlaybackDevice> getAvailableDevices() {
        String hhId = resolveHouseholdId();

        HttpEntity<Void> request = new HttpEntity<>(authHeaders());
        ResponseEntity<JsonNode> response = restTemplate.exchange(
                API_BASE + "/households/{hhId}/groups",
                HttpMethod.GET, request, JsonNode.class, hhId);

        List<PlaybackDevice> devices = new ArrayList<>();
        JsonNode body = response.getBody();
        if (body != null && body.has("players")) {
            for (JsonNode player : body.get("players")) {
                String playerId = player.get("id").asText();
                String playerName = player.get("name").asText();
                deviceNameCache.put(playerId, playerName);
                devices.add(PlaybackDevice.builder()
                        .id(playerId)
                        .name(playerName)
                        .room(player.path("roomName").asText(""))
                        .type("SONOS")
                        .active(false)
                        .build());
            }
        }
        return devices;
    }

    public List<Map<String, String>> getHouseholds() {
        HttpEntity<Void> request = new HttpEntity<>(authHeaders());
        ResponseEntity<JsonNode> response = restTemplate.exchange(
                API_BASE + "/households", HttpMethod.GET, request, JsonNode.class);

        JsonNode body = response.getBody();
        List<Map<String, String>> households = new ArrayList<>();
        if (body != null && body.has("households")) {
            for (JsonNode hh : body.get("households")) {
                String name = hh.has("name") && !hh.get("name").isNull()
                        ? hh.get("name").asText()
                        : "Default (not set in API)";
                households.add(Map.of(
                        "id", hh.get("id").asText(),
                        "name", name
                ));
            }
        }
        return households;
    }

    public void setHouseholdId(String householdId) {
        this.householdId = householdId;
    }

    RestTemplate getRestTemplate() {
        return restTemplate;
    }

    public String getLastGroupId() {
        return lastGroupId;
    }

    // -- Token management --

    public void setRefreshToken(String refreshToken) {
        this.refreshToken = refreshToken;
    }

    synchronized void ensureValidToken() {
        if (accessToken != null && Instant.now().isBefore(tokenExpiry)) {
            return;
        }
        if (refreshToken == null) {
            throw new IllegalStateException("Sonos refresh token not configured — complete OAuth flow first");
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
            throw new IllegalStateException("Empty response from Sonos token endpoint");
        }

        this.accessToken = body.get("access_token").asText();
        int expiresIn = body.get("expires_in").asInt();
        this.tokenExpiry = Instant.now().plusSeconds(expiresIn - 60);

        if (body.has("refresh_token")) {
            this.refreshToken = body.get("refresh_token").asText();
        }

        long hours = expiresIn / 3600;
        long minutes = (expiresIn % 3600) / 60;
        log.info("Sonos access token refreshed, expires in {}h {}m", hours, minutes);
    }

    // -- Internal helpers --

    HttpHeaders authHeaders() {
        ensureValidToken();
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(accessToken);
        return headers;
    }

    String resolveHouseholdId() {
        if (householdId != null) {
            return householdId;
        }
        throw new IllegalStateException("No Sonos household selected — choose one in Settings");
    }

    /**
     * Ensures the given players are in a single Sonos group.
     * Single player: returns its existing group ID.
     * Multiple players: creates a new group via the Sonos API so they play in sync.
     */
    String ensureGrouped(List<String> playerIds) {
        if (playerIds.size() <= 1) {
            List<String> groupIds = resolveGroupIds(playerIds);
            if (groupIds.isEmpty()) {
                throw new IllegalStateException("No group found for player: " + playerIds);
            }
            return groupIds.get(0);
        }

        String hhId = resolveHouseholdId();
        log.info("Creating Sonos group from players: [{}]", describeDevices(playerIds));

        HttpHeaders headers = authHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);

        Map<String, Object> body = Map.of("playerIds", playerIds);
        HttpEntity<Map<String, Object>> request = new HttpEntity<>(body, headers);

        ResponseEntity<JsonNode> response = restTemplate.postForEntity(
                API_BASE + "/households/{hhId}/groups/createGroup",
                request, JsonNode.class, hhId);

        JsonNode responseBody = response.getBody();
        String groupId = null;
        if (responseBody != null) {
            if (responseBody.has("group") && responseBody.get("group").has("id")) {
                groupId = responseBody.get("group").get("id").asText();
            } else if (responseBody.has("id")) {
                groupId = responseBody.get("id").asText();
            }
        }

        if (groupId == null) {
            throw new IllegalStateException("Failed to create Sonos group — unexpected response");
        }

        log.info("Created Sonos group: {} from players: [{}]", groupId, describeDevices(playerIds));
        return groupId;
    }

    List<String> resolveGroupIds(List<String> playerIds) {
        String hhId = resolveHouseholdId();

        HttpEntity<Void> request = new HttpEntity<>(authHeaders());
        ResponseEntity<JsonNode> response = restTemplate.exchange(
                API_BASE + "/households/{hhId}/groups",
                HttpMethod.GET, request, JsonNode.class, hhId);

        JsonNode body = response.getBody();
        if (body == null || !body.has("groups")) {
            return List.of();
        }

        Set<String> targetPlayerIds = new HashSet<>(playerIds);
        Set<String> groupIds = new LinkedHashSet<>();

        log.info("Resolving groups for players: [{}]", describeDevices(new ArrayList<>(targetPlayerIds)));

        for (JsonNode group : body.get("groups")) {
            String groupId = group.get("id").asText();
            String groupName = group.path("name").asText("unnamed");
            JsonNode playerIdsNode = group.get("playerIds");
            if (playerIdsNode != null) {
                List<String> groupPlayerIds = new ArrayList<>();
                for (JsonNode pid : playerIdsNode) {
                    groupPlayerIds.add(pid.asText());
                }
                log.info("Group '{}' (id={}) has players: {}", groupName, groupId, groupPlayerIds);
                for (JsonNode pid : playerIdsNode) {
                    if (targetPlayerIds.contains(pid.asText())) {
                        groupIds.add(groupId);
                        log.info("Matched player {} to group '{}'", describeSingleDevice(pid.asText()), groupName);
                        break;
                    }
                }
            }
        }

        if (groupIds.isEmpty()) {
            log.warn("No groups matched for players: [{}] — playback will not start", describeDevices(new ArrayList<>(targetPlayerIds)));
        }

        return new ArrayList<>(groupIds);
    }

    private String describeDevices(List<String> deviceIds) {
        return deviceIds.stream()
                .map(this::describeSingleDevice)
                .collect(java.util.stream.Collectors.joining(", "));
    }

    private String describeSingleDevice(String deviceId) {
        String name = deviceNameCache.get(deviceId);
        return name != null ? name : deviceId;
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
                log.warn("Sonos API call failed (attempt {}/{}), retrying in {}ms: {}",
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
