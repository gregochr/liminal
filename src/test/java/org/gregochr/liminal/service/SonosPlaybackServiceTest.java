package org.gregochr.liminal.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.gregochr.liminal.config.SonosProperties;
import org.gregochr.liminal.model.PlaybackConfig;
import org.gregochr.liminal.model.PlaybackDevice;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.*;
import org.springframework.web.client.RestTemplate;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SonosPlaybackServiceTest {

    private static final String API_BASE = "https://api.ws.sonos.com/control/api/v1";
    private static final String TOKEN_URL = "https://api.sonos.com/login/v3/oauth/access";
    private static final ObjectMapper mapper = new ObjectMapper();

    @Mock
    private RestTemplate restTemplate;

    private SonosProperties properties;
    private SonosPlaybackService service;
    private PlaybackConfig config;

    @BeforeEach
    void setUp() {
        properties = new SonosProperties();
        properties.setClientId("test-client-id");
        properties.setClientSecret("test-client-secret");
        service = new SonosPlaybackService(restTemplate, properties);
        config = PlaybackConfig.builder()
                .sonosRefreshToken("test-refresh-token")
                .sonosHouseholdId("household-1")
                .build();
    }

    // -- Token management --

    @Test
    void ensureValidToken_refreshesWhenExpired() {
        stubTokenRefresh();

        service.ensureValidToken("test-refresh-token");

        verify(restTemplate).postForEntity(eq(TOKEN_URL), any(HttpEntity.class), eq(JsonNode.class));
    }

    @Test
    void ensureValidToken_skipsRefreshWhenValid() {
        stubTokenRefresh();
        service.ensureValidToken("test-refresh-token"); // first call refreshes

        service.ensureValidToken("test-refresh-token"); // second call should skip

        verify(restTemplate, times(1)).postForEntity(eq(TOKEN_URL), any(HttpEntity.class), eq(JsonNode.class));
    }

    @Test
    void ensureValidToken_throwsWhenNoRefreshToken() {
        assertThatThrownBy(() -> service.ensureValidToken(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("refresh token not configured");
    }

    @Test
    void refreshAccessToken_parsesResponse() {
        stubTokenRefresh();

        service.refreshAccessToken("test-refresh-token");

        // Verify it can make authenticated calls after refresh
        stubGroupsResponse();
        service.getAvailableDevices(config);
    }

    @Test
    void refreshAccessToken_throwsOnEmptyResponse() {
        when(restTemplate.postForEntity(eq(TOKEN_URL), any(HttpEntity.class), eq(JsonNode.class)))
                .thenReturn(ResponseEntity.ok(null));

        assertThatThrownBy(() -> service.refreshAccessToken("test-refresh-token"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Empty response");
    }

    // -- Household resolution --

    @Test
    void resolveHouseholdId_returnsConfigHousehold() {
        assertThat(service.resolveHouseholdId(config)).isEqualTo("household-1");
    }

    @Test
    void resolveHouseholdId_throwsWhenNoHouseholdInConfig() {
        PlaybackConfig noHhConfig = PlaybackConfig.builder()
                .sonosRefreshToken("test-refresh-token")
                .build();

        assertThatThrownBy(() -> service.resolveHouseholdId(noHhConfig))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("No Sonos household selected");
    }

    // -- Playback (session-based) --

    @Test
    void startPlayback_createsSessionAndLoadsStream() {
        stubTokenRefresh();
        service.ensureValidToken("test-refresh-token");
        stubGroupsResponse();
        stubSessionResponse("group-1", "session-abc");

        service.startPlayback(new PlaybackSource.Stream("https://classicfm.com/stream"), List.of("player-1"), config);

        // Verify session creation
        verify(restTemplate).postForEntity(
                eq(API_BASE + "/groups/{groupId}/playbackSession"),
                any(HttpEntity.class), eq(JsonNode.class), eq("group-1"));

        // Verify loadStreamUrl on the session
        @SuppressWarnings("unchecked")
        ArgumentCaptor<HttpEntity<Map<String, Object>>> captor = ArgumentCaptor.forClass(HttpEntity.class);
        verify(restTemplate).postForEntity(
                eq(API_BASE + "/playbackSessions/{sessionId}/playbackSession/loadStreamUrl"),
                captor.capture(), eq(Void.class), eq("session-abc"));

        assertThat(captor.getValue().getBody())
                .containsEntry("streamUrl", "https://classicfm.com/stream")
                .containsEntry("playOnCompletion", true);
    }

    @Test
    void startPlayback_rejectsPlaylistSource() {
        assertThatThrownBy(() ->
                service.startPlayback(new PlaybackSource.Playlist("id"), List.of("player-1"), config))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Stream sources");
    }

    @Test
    void startPlayback_throwsWhenSessionCreationFails() {
        stubTokenRefresh();
        service.ensureValidToken("test-refresh-token");
        stubGroupsResponse();

        // Return session response without sessionId
        when(restTemplate.postForEntity(
                eq(API_BASE + "/groups/{groupId}/playbackSession"),
                any(HttpEntity.class), eq(JsonNode.class), eq("group-1")))
                .thenReturn(ResponseEntity.ok(mapper.createObjectNode()));

        assertThatThrownBy(() ->
                service.startPlayback(new PlaybackSource.Stream("https://stream.url"), List.of("player-1"), config))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Failed to create Sonos playback session");
    }

    // -- Volume --

    @Test
    void setVolume_sendsCorrectValue() {
        stubTokenRefresh();
        service.ensureValidToken("test-refresh-token");
        stubGroupsResponse();

        service.setVolume(List.of("player-1"), 45, config);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<HttpEntity<Map<String, Integer>>> captor = ArgumentCaptor.forClass(HttpEntity.class);
        verify(restTemplate).postForEntity(
                eq(API_BASE + "/groups/{groupId}/groupVolume"),
                captor.capture(), eq(Void.class), eq("group-1"));

        assertThat(captor.getValue().getBody()).containsEntry("volume", 45);
    }

    // -- getVolume --

    @Test
    void getVolume_returnsCurrentVolume() {
        stubTokenRefresh();
        service.ensureValidToken("test-refresh-token");
        stubGroupsResponse();

        ObjectNode volumeBody = mapper.createObjectNode();
        volumeBody.put("volume", 35);
        volumeBody.put("muted", false);

        when(restTemplate.exchange(
                eq(API_BASE + "/groups/{groupId}/groupVolume"),
                eq(HttpMethod.GET), any(), eq(JsonNode.class), eq("group-1")))
                .thenReturn(ResponseEntity.ok(volumeBody));

        int volume = service.getVolume(List.of("player-1"), config);

        assertThat(volume).isEqualTo(35);
    }

    @Test
    void getVolume_returnsZeroWhenNoGroups() {
        stubTokenRefresh();
        service.ensureValidToken("test-refresh-token");
        stubGroupsResponse();

        int volume = service.getVolume(List.of("unknown-player"), config);

        assertThat(volume).isEqualTo(0);
    }

    @Test
    void getVolume_returnsZeroWhenNoVolumeField() {
        stubTokenRefresh();
        service.ensureValidToken("test-refresh-token");
        stubGroupsResponse();

        when(restTemplate.exchange(
                eq(API_BASE + "/groups/{groupId}/groupVolume"),
                eq(HttpMethod.GET), any(), eq(JsonNode.class), eq("group-1")))
                .thenReturn(ResponseEntity.ok(mapper.createObjectNode()));

        int volume = service.getVolume(List.of("player-1"), config);

        assertThat(volume).isEqualTo(0);
    }

    // -- Pause --

    @Test
    void pause_sendsRequest() {
        stubTokenRefresh();
        service.ensureValidToken("test-refresh-token");
        stubGroupsResponse();

        service.pause(List.of("player-1"), config);

        verify(restTemplate).postForEntity(
                eq(API_BASE + "/groups/{groupId}/playback/pause"),
                any(HttpEntity.class), eq(Void.class), eq("group-1"));
    }

    // -- Device listing --

    @Test
    void getAvailableDevices_parsesPlayers() {
        stubTokenRefresh();
        service.ensureValidToken("test-refresh-token");

        ObjectNode groupsBody = mapper.createObjectNode();
        var players = groupsBody.putArray("players");
        ObjectNode player = players.addObject();
        player.put("id", "player-1");
        player.put("name", "Sonos Era 100");
        player.put("roomName", "Kitchen");

        when(restTemplate.exchange(
                eq(API_BASE + "/households/{hhId}/groups"),
                eq(HttpMethod.GET), any(), eq(JsonNode.class), eq("household-1")))
                .thenReturn(ResponseEntity.ok(groupsBody));

        List<PlaybackDevice> devices = service.getAvailableDevices(config);

        assertThat(devices).hasSize(1);
        assertThat(devices.get(0).getId()).isEqualTo("player-1");
        assertThat(devices.get(0).getName()).isEqualTo("Sonos Era 100");
        assertThat(devices.get(0).getRoom()).isEqualTo("Kitchen");
        assertThat(devices.get(0).getType()).isEqualTo("SONOS");
    }

    // -- Households listing --

    @Test
    void getHouseholds_parsesResponse() {
        stubTokenRefresh();

        ObjectNode hhBody = mapper.createObjectNode();
        var households = hhBody.putArray("households");
        ObjectNode hh = households.addObject();
        hh.put("id", "hh-1");
        hh.put("name", "My Home");

        when(restTemplate.exchange(
                eq(API_BASE + "/households"), eq(HttpMethod.GET), any(), eq(JsonNode.class)))
                .thenReturn(ResponseEntity.ok(hhBody));

        List<Map<String, String>> result = service.getHouseholds(config);

        assertThat(result).hasSize(1);
        assertThat(result.get(0)).containsEntry("id", "hh-1").containsEntry("name", "My Home");
    }

    @Test
    void getHouseholds_handlesNullName() {
        stubTokenRefresh();

        ObjectNode hhBody = mapper.createObjectNode();
        var households = hhBody.putArray("households");
        ObjectNode hh = households.addObject();
        hh.put("id", "hh-1");
        hh.putNull("name");

        when(restTemplate.exchange(
                eq(API_BASE + "/households"), eq(HttpMethod.GET), any(), eq(JsonNode.class)))
                .thenReturn(ResponseEntity.ok(hhBody));

        List<Map<String, String>> result = service.getHouseholds(config);

        assertThat(result.get(0)).containsEntry("name", "Default (not set in API)");
    }

    // -- Retry --

    @Test
    void executeWithRetry_succeedsAfterTransientFailure() {
        int[] count = {0};
        service.executeWithRetry(() -> {
            count[0]++;
            if (count[0] < 2) {
                throw new RuntimeException("Transient error");
            }
        });

        assertThat(count[0]).isEqualTo(2);
    }

    @Test
    void executeWithRetry_throwsAfterMaxRetries() {
        assertThatThrownBy(() ->
                service.executeWithRetry(() -> {
                    throw new RuntimeException("Persistent error");
                }))
                .isInstanceOf(RuntimeException.class)
                .hasMessage("Persistent error");
    }

    // -- Group creation (ensureGrouped) --

    @Test
    void ensureGrouped_returnsSinglePlayerExistingGroup() {
        stubTokenRefresh();
        service.ensureValidToken("test-refresh-token");
        stubGroupsResponse();

        String groupId = service.ensureGrouped(List.of("player-1"), config);

        assertThat(groupId).isEqualTo("group-1");
        // Should NOT call createGroup
        verify(restTemplate, never()).postForEntity(
                eq(API_BASE + "/households/{hhId}/groups/createGroup"),
                any(HttpEntity.class), eq(JsonNode.class), anyString());
    }

    @Test
    void ensureGrouped_throwsWhenSinglePlayerNotFound() {
        stubTokenRefresh();
        service.ensureValidToken("test-refresh-token");
        stubGroupsResponse();

        assertThatThrownBy(() -> service.ensureGrouped(List.of("unknown-player"), config))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("No group found");
    }

    @Test
    void ensureGrouped_createsGroupForMultiplePlayers() {
        stubTokenRefresh();
        service.ensureValidToken("test-refresh-token");
        stubCreateGroupResponse("new-group-1");

        String groupId = service.ensureGrouped(List.of("player-1", "player-2"), config);

        assertThat(groupId).isEqualTo("new-group-1");

        @SuppressWarnings("unchecked")
        ArgumentCaptor<HttpEntity<Map<String, Object>>> captor = ArgumentCaptor.forClass(HttpEntity.class);
        verify(restTemplate).postForEntity(
                eq(API_BASE + "/households/{hhId}/groups/createGroup"),
                captor.capture(), eq(JsonNode.class), eq("household-1"));

        @SuppressWarnings("unchecked")
        List<String> sentPlayerIds = (List<String>) captor.getValue().getBody().get("playerIds");
        assertThat(sentPlayerIds).containsExactly("player-1", "player-2");
    }

    @Test
    void ensureGrouped_throwsWhenCreateGroupFails() {
        stubTokenRefresh();
        service.ensureValidToken("test-refresh-token");

        when(restTemplate.postForEntity(
                eq(API_BASE + "/households/{hhId}/groups/createGroup"),
                any(HttpEntity.class), eq(JsonNode.class), eq("household-1")))
                .thenReturn(ResponseEntity.ok(mapper.createObjectNode()));

        assertThatThrownBy(() -> service.ensureGrouped(List.of("player-1", "player-2"), config))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Failed to create Sonos group");
    }

    @Test
    void startPlayback_groupsMultiplePlayersBeforeSession() {
        stubTokenRefresh();
        service.ensureValidToken("test-refresh-token");
        stubCreateGroupResponse("synced-group");
        stubSessionResponse("synced-group", "session-xyz");

        service.startPlayback(
                new PlaybackSource.Stream("https://classicfm.com/stream"),
                List.of("player-1", "player-2"), config);

        // Verify group creation was called
        verify(restTemplate).postForEntity(
                eq(API_BASE + "/households/{hhId}/groups/createGroup"),
                any(HttpEntity.class), eq(JsonNode.class), eq("household-1"));

        // Verify session was created on the new group (not individual groups)
        verify(restTemplate).postForEntity(
                eq(API_BASE + "/groups/{groupId}/playbackSession"),
                any(HttpEntity.class), eq(JsonNode.class), eq("synced-group"));

        // Verify stream loaded on that session
        verify(restTemplate).postForEntity(
                eq(API_BASE + "/playbackSessions/{sessionId}/playbackSession/loadStreamUrl"),
                any(HttpEntity.class), eq(Void.class), eq("session-xyz"));
    }

    // -- Group resolution --

    @Test
    void resolveGroupIds_mapsPlayerToGroup() {
        stubTokenRefresh();
        service.ensureValidToken("test-refresh-token");
        stubGroupsResponse();

        List<String> groupIds = service.resolveGroupIds(List.of("player-1"), config);

        assertThat(groupIds).containsExactly("group-1");
    }

    @Test
    void resolveGroupIds_returnsMultipleGroups() {
        stubTokenRefresh();
        service.ensureValidToken("test-refresh-token");

        ObjectNode groupsBody = mapper.createObjectNode();
        var groups = groupsBody.putArray("groups");

        ObjectNode group1 = groups.addObject();
        group1.put("id", "group-1");
        group1.putArray("playerIds").add("player-1");

        ObjectNode group2 = groups.addObject();
        group2.put("id", "group-2");
        group2.putArray("playerIds").add("player-2");

        when(restTemplate.exchange(
                eq(API_BASE + "/households/{hhId}/groups"),
                eq(HttpMethod.GET), any(), eq(JsonNode.class), eq("household-1")))
                .thenReturn(ResponseEntity.ok(groupsBody));

        List<String> groupIds = service.resolveGroupIds(List.of("player-1", "player-2"), config);

        assertThat(groupIds).containsExactlyInAnyOrder("group-1", "group-2");
    }

    @Test
    void resolveGroupIds_returnsEmptyWhenNoMatch() {
        stubTokenRefresh();
        service.ensureValidToken("test-refresh-token");
        stubGroupsResponse();

        List<String> groupIds = service.resolveGroupIds(List.of("unknown-player"), config);

        assertThat(groupIds).isEmpty();
    }

    // -- Helpers --

    private void stubTokenRefresh() {
        ObjectNode tokenBody = mapper.createObjectNode();
        tokenBody.put("access_token", "test-access-token");
        tokenBody.put("expires_in", 3600);
        tokenBody.put("refresh_token", "new-refresh-token");

        when(restTemplate.postForEntity(eq(TOKEN_URL), any(HttpEntity.class), eq(JsonNode.class)))
                .thenReturn(ResponseEntity.ok(tokenBody));
    }

    private void stubGroupsResponse() {
        ObjectNode groupsBody = mapper.createObjectNode();
        var groups = groupsBody.putArray("groups");
        ObjectNode group = groups.addObject();
        group.put("id", "group-1");
        group.put("name", "Lounge");
        group.putArray("playerIds").add("player-1");

        when(restTemplate.exchange(
                eq(API_BASE + "/households/{hhId}/groups"),
                eq(HttpMethod.GET), any(), eq(JsonNode.class), eq("household-1")))
                .thenReturn(ResponseEntity.ok(groupsBody));
    }

    private void stubCreateGroupResponse(String newGroupId) {
        ObjectNode responseBody = mapper.createObjectNode();
        ObjectNode group = responseBody.putObject("group");
        group.put("id", newGroupId);
        group.put("name", "Created Group");

        when(restTemplate.postForEntity(
                eq(API_BASE + "/households/{hhId}/groups/createGroup"),
                any(HttpEntity.class), eq(JsonNode.class), eq("household-1")))
                .thenReturn(ResponseEntity.ok(responseBody));
    }

    private void stubSessionResponse(String groupId, String sessionId) {
        ObjectNode sessionBody = mapper.createObjectNode();
        sessionBody.put("sessionId", sessionId);

        when(restTemplate.postForEntity(
                eq(API_BASE + "/groups/{groupId}/playbackSession"),
                any(HttpEntity.class), eq(JsonNode.class), eq(groupId)))
                .thenReturn(ResponseEntity.ok(sessionBody));

        // Also stub the loadStreamUrl call
        when(restTemplate.postForEntity(
                eq(API_BASE + "/playbackSessions/{sessionId}/playbackSession/loadStreamUrl"),
                any(HttpEntity.class), eq(Void.class), eq(sessionId)))
                .thenReturn(ResponseEntity.ok(null));
    }
}
