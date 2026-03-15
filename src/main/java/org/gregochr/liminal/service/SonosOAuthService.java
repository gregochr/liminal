package org.gregochr.liminal.service;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.extern.slf4j.Slf4j;
import org.gregochr.liminal.config.SonosProperties;
import org.gregochr.liminal.model.PlaybackConfig;
import org.gregochr.liminal.repository.PlaybackConfigRepository;
import org.springframework.http.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestTemplate;

@Service
@Slf4j
public class SonosOAuthService {

    private static final String AUTHORIZE_URL = "https://api.sonos.com/login/v3/oauth";
    private static final String TOKEN_URL = "https://api.sonos.com/login/v3/oauth/access";

    private final SonosProperties properties;
    private final RestTemplate restTemplate;
    private final SonosPlaybackService playbackService;
    private final PlaybackConfigRepository configRepository;

    public SonosOAuthService(SonosProperties properties,
                             RestTemplate restTemplate,
                             SonosPlaybackService playbackService,
                             PlaybackConfigRepository configRepository) {
        this.properties = properties;
        this.restTemplate = restTemplate;
        this.playbackService = playbackService;
        this.configRepository = configRepository;
    }

    public String buildAuthorizeUrl(String state) {
        return AUTHORIZE_URL
                + "?response_type=code"
                + "&client_id=" + properties.getClientId()
                + "&redirect_uri=" + properties.getRedirectUri()
                + "&scope=playback-control-all"
                + "&state=" + state;
    }

    @Transactional
    public void exchangeCodeForTokens(String code) {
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
            throw new IllegalStateException("Empty response from Sonos token endpoint");
        }

        String refreshToken = body.get("refresh_token").asText();
        playbackService.setRefreshToken(refreshToken);

        // Persist to all Sonos-enabled configs (shared credential)
        for (PlaybackConfig config : configRepository.findAll()) {
            config.setSonosRefreshToken(refreshToken);
            configRepository.save(config);
        }

        log.info("Sonos OAuth completed — refresh token stored in memory and database");
    }
}
