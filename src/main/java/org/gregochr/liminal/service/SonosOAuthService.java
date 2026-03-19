package org.gregochr.liminal.service;

import lombok.extern.slf4j.Slf4j;
import org.gregochr.liminal.repository.PlaybackConfigRepository;
import org.gregochr.sonos.SonosOAuthClient;
import org.gregochr.sonos.model.SonosTokens;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Slf4j
public class SonosOAuthService {

    private final SonosOAuthClient sonosOAuthClient;
    private final PlaybackConfigRepository configRepository;

    public SonosOAuthService(SonosOAuthClient sonosOAuthClient,
                             PlaybackConfigRepository configRepository) {
        this.sonosOAuthClient = sonosOAuthClient;
        this.configRepository = configRepository;
    }

    public String buildAuthorizeUrl(String state) {
        return sonosOAuthClient.buildAuthorizeUrl(state);
    }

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
