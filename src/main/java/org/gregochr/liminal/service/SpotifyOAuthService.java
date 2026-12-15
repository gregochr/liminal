package org.gregochr.liminal.service;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.extern.slf4j.Slf4j;
import org.gregochr.liminal.properties.SpotifyProperties;
import org.gregochr.liminal.model.PlaybackConfig;
import org.gregochr.liminal.repository.PlaybackConfigRepository;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestTemplate;

/** Connects a user to Spotify: builds the authorisation URL and stores the tokens it returns. */
@Service
@Slf4j
public class SpotifyOAuthService {

    private static final String AUTHORIZE_URL = "https://accounts.spotify.com/authorize";
    private static final String TOKEN_URL = "https://accounts.spotify.com/api/token";
    private static final String SCOPES =
            "user-modify-playback-state user-read-playback-state user-read-currently-playing";

    private final SpotifyProperties properties;
    private final RestTemplate restTemplate;
    private final PlaybackConfigRepository configRepository;

    /** Creates the service with the Spotify settings, the HTTP client and the settings store. */
    public SpotifyOAuthService(SpotifyProperties properties,
                               RestTemplate restTemplate,
                               PlaybackConfigRepository configRepository) {
        this.properties = properties;
        this.restTemplate = restTemplate;
        this.configRepository = configRepository;
    }

    /** Builds the Spotify authorisation URL carrying the given state. */
    public String buildAuthorizeUrl(Long userId, String state) {
        return AUTHORIZE_URL
                + "?response_type=code"
                + "&client_id=" + properties.getClientId()
                + "&redirect_uri=" + properties.getRedirectUri()
                + "&scope=" + SCOPES.replace(" ", "%20")
                + "&state=" + state;
    }

    /** Exchanges the authorisation code for tokens and stores them for the user. */
    public void exchangeCodeForTokens(Long userId, String code) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_FORM_URLENCODED);
        headers.setBasicAuth(properties.getClientId(), properties.getClientSecret());

        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "authorization_code");
        form.add("code", code);
        form.add("redirect_uri", properties.getRedirectUri());

        HttpEntity<MultiValueMap<String, String>> request = new HttpEntity<>(form, headers);
        ResponseEntity<JsonNode> response = restTemplate.postForEntity(TOKEN_URL, request, JsonNode.class);

        JsonNode body = response.getBody();
        if (body == null) {
            throw new IllegalStateException("Empty response from Spotify token endpoint");
        }

        String refreshToken = body.get("refresh_token").asText();

        PlaybackConfig config = configRepository.findByUserId(userId)
                .orElseThrow(() -> new IllegalStateException("No PlaybackConfig found for user " + userId));

        config.setSpotifyRefreshToken(refreshToken);
        config.setSpotifyConnected(true);
        configRepository.save(config);

        log.info("Spotify OAuth completed for user {} — refresh token stored", userId);
    }
}
