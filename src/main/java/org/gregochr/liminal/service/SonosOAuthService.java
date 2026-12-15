package org.gregochr.liminal.service;

import lombok.extern.slf4j.Slf4j;
import org.gregochr.liminal.repository.PlaybackConfigRepository;
import org.gregochr.sonos.SonosOAuthClient;
import org.gregochr.sonos.model.SonosTokens;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Connects a user to Sonos: builds the authorisation URL and stores the tokens it returns. */
@Service
@Slf4j
public class SonosOAuthService {

    private final SonosOAuthClient sonosOAuthClient;
    private final PlaybackConfigRepository configRepository;

    /** Creates the service with the Sonos OAuth client and the settings store. */
    public SonosOAuthService(SonosOAuthClient sonosOAuthClient,
                             PlaybackConfigRepository configRepository) {
        this.sonosOAuthClient = sonosOAuthClient;
        this.configRepository = configRepository;
    }

    /** Builds the Sonos authorisation URL carrying the given state. */
    public String buildAuthorizeUrl(String state) {
        return sonosOAuthClient.buildAuthorizeUrl(state);
    }

    /** Exchanges the authorisation code for tokens and stores them for the user. */
    @Transactional
    public void exchangeCodeForTokens(Long userId, String code) {
        SonosTokens tokens = sonosOAuthClient.exchangeCode(code);
        configRepository.findByUserId(userId).ifPresent(config -> {
            config.setSonosRefreshToken(tokens.refreshToken());
            configRepository.save(config);
        });
        log.info("Sonos OAuth completed — refresh token stored for userId={}", userId);
    }
}
