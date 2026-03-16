package org.gregochr.liminal.service;

import lombok.extern.slf4j.Slf4j;
import org.gregochr.liminal.model.PlaybackConfig;
import org.gregochr.liminal.repository.PlaybackConfigRepository;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@Service
@Slf4j
public class SleepService {

    private static final int DEFAULT_RAMP_MINUTES = 25;
    private static final int DEFAULT_START_VOLUME = 40;

    private static final Map<String, String> CLASSIC_FM_STREAM_URLS = Map.of(
            "classicfm", "http://media-ice.musicradio.com/ClassicFMMP3",
            "classicfm-calm", "http://media-ice.musicradio.com/ClassicFMCalmMP3",
            "classicfm-movies", "http://media-ice.musicradio.com/ClassicFMMoviesMP3"
    );

    private final PlaybackConfigRepository configRepository;
    private final SonosPlaybackService sonosPlaybackService;
    private final SpotifyPlaybackService spotifyPlaybackService;

    private final Set<Long> activeSleepSessions = ConcurrentHashMap.newKeySet();
    private final ExecutorService executor = Executors.newCachedThreadPool();

    public SleepService(PlaybackConfigRepository configRepository,
                        SonosPlaybackService sonosPlaybackService,
                        SpotifyPlaybackService spotifyPlaybackService) {
        this.configRepository = configRepository;
        this.sonosPlaybackService = sonosPlaybackService;
        this.spotifyPlaybackService = spotifyPlaybackService;
    }

    public void startSleep(Long userId) {
        if (!activeSleepSessions.add(userId)) {
            throw new IllegalStateException("Sleep session already active");
        }

        PlaybackConfig config = configRepository.findByUserId(userId)
                .orElseThrow(() -> {
                    activeSleepSessions.remove(userId);
                    return new IllegalArgumentException("No PlaybackConfig found for user " + userId);
                });

        // Load Sonos credentials
        if (config.getSonosRefreshToken() != null) {
            sonosPlaybackService.setRefreshToken(config.getSonosRefreshToken());
        }
        if (config.getSonosHouseholdId() != null) {
            sonosPlaybackService.setHouseholdId(config.getSonosHouseholdId());
        }

        log.info("Sleep session starting for user {}", userId);
        executor.submit(() -> runSleepRamp(userId, config));
    }

    public void stopSleep(Long userId) {
        boolean wasActive = activeSleepSessions.remove(userId);
        if (wasActive) {
            log.info("Sleep session stopped for user {}", userId);
        }

        // Pause playback immediately
        PlaybackConfig config = configRepository.findByUserId(userId).orElse(null);
        if (config != null) {
            try {
                resolvePlaybackService(config.getSleepServiceType()).pause(resolveDeviceIds(config));
            } catch (Exception e) {
                log.warn("Failed to pause playback on sleep stop for user {}: {}", userId, e.getMessage());
            }
        }
    }

    public boolean isActive(Long userId) {
        return activeSleepSessions.contains(userId);
    }

    void runSleepRamp(Long userId, PlaybackConfig config) {
        PlaybackService playbackService = resolvePlaybackService(config.getSleepServiceType());
        PlaybackSource source = resolveSource(config);
        List<String> deviceIds = resolveDeviceIds(config);

        int rampMinutes = config.getSleepRampMinutes() != null ? config.getSleepRampMinutes() : DEFAULT_RAMP_MINUTES;
        int startVolume = DEFAULT_START_VOLUME;

        try {
            // Start playback at initial volume
            playbackService.startPlayback(source, deviceIds);
            playbackService.setVolume(deviceIds, startVolume);
            log.info("Sleep playback started for user {} at volume {}, ramping down over {} min", userId, startVolume, rampMinutes);

            // Ramp volume down to 0
            int steps = Math.min(startVolume, rampMinutes);
            if (steps <= 0) steps = 1;
            long intervalMs = (long) rampMinutes * 60_000 / steps;
            int volumePerStep = startVolume / steps;

            for (int i = 1; i <= steps; i++) {
                sleep(intervalMs);

                if (!activeSleepSessions.contains(userId)) {
                    log.info("Sleep ramp stopped for user {}", userId);
                    return;
                }

                int currentVolume = startVolume - (volumePerStep * i);
                if (i == steps) {
                    currentVolume = 0;
                }
                currentVolume = Math.max(currentVolume, 0);

                playbackService.setVolume(deviceIds, currentVolume);
                log.debug("Sleep ramp for user {}: volume set to {}", userId, currentVolume);
            }

            // Ramp complete — stop playback
            playbackService.pause(deviceIds);
            log.info("Sleep ramp complete for user {} — playback stopped", userId);

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.info("Sleep ramp interrupted for user {}", userId);
        } catch (Exception e) {
            log.error("Sleep ramp failed for user {}: {}", userId, e.getMessage(), e);
        } finally {
            activeSleepSessions.remove(userId);
        }
    }

    // Package-private for testing
    void markActive(Long userId) {
        activeSleepSessions.add(userId);
    }

    void sleep(long millis) throws InterruptedException {
        Thread.sleep(millis);
    }

    PlaybackService resolvePlaybackService(String serviceType) {
        if ("SPOTIFY".equalsIgnoreCase(serviceType)) {
            return spotifyPlaybackService;
        }
        return sonosPlaybackService;
    }

    PlaybackSource resolveSource(PlaybackConfig config) {
        if ("SPOTIFY".equalsIgnoreCase(config.getSleepServiceType())) {
            return new PlaybackSource.Playlist(config.getSleepPlaylistId());
        }
        String streamId = config.getSleepStreamId();
        String url = CLASSIC_FM_STREAM_URLS.getOrDefault(streamId, streamId);
        return new PlaybackSource.Stream(url);
    }

    List<String> resolveDeviceIds(PlaybackConfig config) {
        if ("SPOTIFY".equalsIgnoreCase(config.getSleepServiceType())) {
            return config.getSpotifyDeviceId() != null
                    ? List.of(config.getSpotifyDeviceId())
                    : List.of();
        }
        return config.getSonosDeviceIds() != null
                ? config.getSonosDeviceIds()
                : List.of();
    }
}
