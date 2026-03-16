package org.gregochr.liminal.service;

import lombok.extern.slf4j.Slf4j;
import org.gregochr.liminal.model.PlaybackConfig;
import org.gregochr.liminal.model.PlaybackDevice;
import org.gregochr.liminal.repository.PlaybackConfigRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Service
@Slf4j
public class PlaybackConfigService {

    private final PlaybackConfigRepository configRepository;
    private final SonosPlaybackService sonosPlaybackService;
    private final SpotifyPlaybackService spotifyPlaybackService;

    public PlaybackConfigService(PlaybackConfigRepository configRepository,
                                 SonosPlaybackService sonosPlaybackService,
                                 SpotifyPlaybackService spotifyPlaybackService) {
        this.configRepository = configRepository;
        this.sonosPlaybackService = sonosPlaybackService;
        this.spotifyPlaybackService = spotifyPlaybackService;
    }

    public PlaybackConfig getConfig(Long userId) {
        return configRepository.findByUserId(userId)
                .orElseThrow(() -> new IllegalArgumentException("No PlaybackConfig found for user " + userId));
    }

    public PlaybackConfig updateConfig(Long userId, PlaybackConfig updated) {
        PlaybackConfig existing = getConfig(userId);

        existing.setWakeServiceType(updated.getWakeServiceType());
        existing.setWakeStreamId(updated.getWakeStreamId());
        existing.setWakePlaylistId(updated.getWakePlaylistId());
        existing.setSleepServiceType(updated.getSleepServiceType());
        existing.setSleepStreamId(updated.getSleepStreamId());
        existing.setSleepPlaylistId(updated.getSleepPlaylistId());
        existing.setSonosDeviceIds(updated.getSonosDeviceIds());
        existing.setSpotifyDeviceId(updated.getSpotifyDeviceId());
        if (updated.getSleepRampMinutes() != null) {
            existing.setSleepRampMinutes(updated.getSleepRampMinutes());
        }

        PlaybackConfig saved = configRepository.save(existing);
        log.info("Updated PlaybackConfig for user {}", userId);
        return saved;
    }

    public PlaybackConfig toggleSonos(Long userId, boolean enabled) {
        PlaybackConfig config = getConfig(userId);
        config.setSonosEnabled(enabled);
        log.info("Sonos {} for user {}", enabled ? "enabled" : "disabled", userId);
        return configRepository.save(config);
    }

    public PlaybackConfig toggleSpotify(Long userId, boolean enabled) {
        PlaybackConfig config = getConfig(userId);

        if (enabled && !config.isSpotifyConnected()) {
            throw new IllegalStateException("Cannot enable Spotify — OAuth not completed. Connect Spotify first.");
        }

        config.setSpotifyEnabled(enabled);
        log.info("Spotify {} for user {}", enabled ? "enabled" : "disabled", userId);
        return configRepository.save(config);
    }

    public List<Map<String, String>> getHouseholds() {
        return sonosPlaybackService.getHouseholds();
    }

    public PlaybackConfig setHousehold(Long userId, String householdId) {
        PlaybackConfig config = getConfig(userId);
        config.setSonosHouseholdId(householdId);
        sonosPlaybackService.setHouseholdId(householdId);
        log.info("Set Sonos household to {} for user {}", householdId, userId);
        return configRepository.save(config);
    }

    public List<PlaybackDevice> getAvailableDevices(Long userId) {
        PlaybackConfig config = getConfig(userId);
        List<PlaybackDevice> devices = new ArrayList<>();

        if (config.isSonosEnabled()) {
            try {
                if (config.getSonosRefreshToken() != null) {
                    sonosPlaybackService.setRefreshToken(config.getSonosRefreshToken());
                }
                if (config.getSonosHouseholdId() != null) {
                    sonosPlaybackService.setHouseholdId(config.getSonosHouseholdId());
                }
                devices.addAll(sonosPlaybackService.getAvailableDevices());
            } catch (Exception e) {
                log.warn("Failed to fetch Sonos devices: {}", e.getMessage());
            }
        }

        if (config.isSpotifyEnabled()) {
            try {
                devices.addAll(spotifyPlaybackService.getAvailableDevices());
            } catch (Exception e) {
                log.warn("Failed to fetch Spotify devices: {}", e.getMessage());
            }
        }

        return devices;
    }
}
