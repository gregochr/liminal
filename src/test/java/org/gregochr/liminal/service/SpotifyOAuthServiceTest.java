package org.gregochr.liminal.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.gregochr.liminal.properties.SpotifyProperties;
import org.gregochr.liminal.model.PlaybackConfig;
import org.gregochr.liminal.model.User;
import org.gregochr.liminal.repository.PlaybackConfigRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestTemplate;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SpotifyOAuthServiceTest {

    private static final String TOKEN_URL = "https://accounts.spotify.com/api/token";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Mock
    private RestTemplate restTemplate;

    @Mock
    private PlaybackConfigRepository configRepository;

    private SpotifyProperties properties;
    private SpotifyOAuthService service;

    @BeforeEach
    void setUp() {
        properties = new SpotifyProperties();
        properties.setClientId("spotify-client-id");
        properties.setClientSecret("spotify-client-secret");
        properties.setRedirectUri("https://liminal.test/api/auth/spotify/callback");
        service = new SpotifyOAuthService(properties, restTemplate, configRepository);
    }

    @Test
    void buildAuthorizeUrl_containsRequiredParams() {
        String url = service.buildAuthorizeUrl(1L, "test-state");

        assertThat(url)
                .contains("response_type=code")
                .contains("client_id=spotify-client-id")
                .contains("redirect_uri=https://liminal.test/api/auth/spotify/callback")
                .contains("user-modify-playback-state")
                .contains("user-read-playback-state")
                .contains("user-read-currently-playing")
                .contains("state=test-state");
    }

    @Test
    void exchangeCodeForTokens_storesRefreshTokenAndSetsConnected() {
        ObjectNode tokenBody = MAPPER.createObjectNode();
        tokenBody.put("access_token", "access-123");
        tokenBody.put("refresh_token", "refresh-789");
        tokenBody.put("expires_in", 3600);

        when(restTemplate.postForEntity(eq(TOKEN_URL), any(HttpEntity.class), eq(JsonNode.class)))
                .thenReturn(ResponseEntity.ok(tokenBody));

        PlaybackConfig config = PlaybackConfig.builder()
                .id(9L)
                .user(User.builder().id(1L).build())
                .build();
        when(configRepository.findByUserId(1L)).thenReturn(Optional.of(config));

        service.exchangeCodeForTokens(1L, "auth-code-abc");

        @SuppressWarnings("unchecked")
        ArgumentCaptor<HttpEntity<MultiValueMap<String, String>>> tokenRequestCaptor =
                ArgumentCaptor.forClass(HttpEntity.class);
        verify(restTemplate).postForEntity(eq(TOKEN_URL), tokenRequestCaptor.capture(), eq(JsonNode.class));

        HttpEntity<MultiValueMap<String, String>> tokenRequest = tokenRequestCaptor.getValue();
        assertThat(tokenRequest.getBody()).containsEntry("grant_type", List.of("authorization_code"));
        assertThat(tokenRequest.getBody()).containsEntry("code", List.of("auth-code-abc"));
        assertThat(tokenRequest.getBody()).containsEntry("redirect_uri",
                List.of("https://liminal.test/api/auth/spotify/callback"));
        assertThat(tokenRequest.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_FORM_URLENCODED);
        assertThat(tokenRequest.getHeaders().get(HttpHeaders.AUTHORIZATION))
                .singleElement().asString().startsWith("Basic ");

        ArgumentCaptor<PlaybackConfig> captor = ArgumentCaptor.forClass(PlaybackConfig.class);
        verify(configRepository).save(captor.capture());

        PlaybackConfig saved = captor.getValue();
        assertThat(saved.getSpotifyRefreshToken()).isEqualTo("refresh-789");
        assertThat(saved.isSpotifyConnected()).isTrue();
    }

    @Test
    void exchangeCodeForTokens_throwsWhenNoConfig() {
        ObjectNode tokenBody = MAPPER.createObjectNode();
        tokenBody.put("access_token", "access-123");
        tokenBody.put("refresh_token", "refresh-789");
        tokenBody.put("expires_in", 3600);

        when(restTemplate.postForEntity(eq(TOKEN_URL), any(HttpEntity.class), eq(JsonNode.class)))
                .thenReturn(ResponseEntity.ok(tokenBody));
        when(configRepository.findByUserId(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.exchangeCodeForTokens(99L, "code"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("No PlaybackConfig found");
    }

    @Test
    void exchangeCodeForTokens_throwsOnEmptyResponse() {
        when(restTemplate.postForEntity(eq(TOKEN_URL), any(HttpEntity.class), eq(JsonNode.class)))
                .thenReturn(ResponseEntity.ok(null));

        assertThatThrownBy(() -> service.exchangeCodeForTokens(1L, "code"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Empty response");
    }
}
