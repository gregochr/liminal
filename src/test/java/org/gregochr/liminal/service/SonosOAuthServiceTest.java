package org.gregochr.liminal.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.gregochr.liminal.config.SonosProperties;
import org.gregochr.liminal.model.PlaybackConfig;
import org.gregochr.liminal.repository.PlaybackConfigRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpEntity;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestTemplate;

import java.util.Optional;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SonosOAuthServiceTest {

    private static final String TOKEN_URL = "https://api.sonos.com/login/v3/oauth/access";
    private static final ObjectMapper mapper = new ObjectMapper();

    @Mock
    private RestTemplate restTemplate;

    @Mock
    private PlaybackConfigRepository configRepository;

    private SonosProperties properties;
    private SonosOAuthService service;

    @BeforeEach
    void setUp() {
        properties = new SonosProperties();
        properties.setClientId("sonos-client-id");
        properties.setClientSecret("sonos-client-secret");
        properties.setRedirectUri("https://liminal.test/api/auth/sonos/callback");
        service = new SonosOAuthService(properties, restTemplate, configRepository);
    }

    @Test
    void buildAuthorizeUrl_containsRequiredParams() {
        String url = service.buildAuthorizeUrl("test-state");

        assertThat(url)
                .contains("response_type=code")
                .contains("client_id=sonos-client-id")
                .contains("redirect_uri=https://liminal.test/api/auth/sonos/callback")
                .contains("scope=playback-control-all")
                .contains("state=test-state");
    }

    @Test
    void exchangeCodeForTokens_storesRefreshTokenInDatabase() {
        ObjectNode tokenBody = mapper.createObjectNode();
        tokenBody.put("access_token", "access-123");
        tokenBody.put("refresh_token", "refresh-456");
        tokenBody.put("expires_in", 3600);

        when(restTemplate.postForEntity(eq(TOKEN_URL), any(HttpEntity.class), eq(JsonNode.class)))
                .thenReturn(ResponseEntity.ok(tokenBody));

        PlaybackConfig config = new PlaybackConfig();
        when(configRepository.findByUserId(1L)).thenReturn(Optional.of(config));
        when(configRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        service.exchangeCodeForTokens(1L, "auth-code-xyz");

        verify(configRepository).save(argThat(c -> "refresh-456".equals(c.getSonosRefreshToken())));
    }

    @Test
    void exchangeCodeForTokens_sendsCorrectRequest() {
        ObjectNode tokenBody = mapper.createObjectNode();
        tokenBody.put("access_token", "access-123");
        tokenBody.put("refresh_token", "refresh-456");
        tokenBody.put("expires_in", 3600);

        when(restTemplate.postForEntity(eq(TOKEN_URL), any(HttpEntity.class), eq(JsonNode.class)))
                .thenReturn(ResponseEntity.ok(tokenBody));
        when(configRepository.findByUserId(1L)).thenReturn(Optional.empty());

        service.exchangeCodeForTokens(1L, "auth-code-xyz");

        verify(restTemplate).postForEntity(eq(TOKEN_URL), any(HttpEntity.class), eq(JsonNode.class));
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
