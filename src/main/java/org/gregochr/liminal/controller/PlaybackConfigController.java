package org.gregochr.liminal.controller;

import org.gregochr.liminal.model.PlaybackConfig;
import org.gregochr.liminal.model.PlaybackDevice;
import org.gregochr.liminal.service.PlaybackConfigService;
import org.gregochr.liminal.service.PlaybackService;
import org.gregochr.liminal.service.PlaybackSource;
import org.gregochr.liminal.service.SonosPlaybackService;
import org.gregochr.liminal.service.SpotifyPlaybackService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/config")
public class PlaybackConfigController {

    private final PlaybackConfigService configService;
    private final SonosPlaybackService sonosPlaybackService;
    private final SpotifyPlaybackService spotifyPlaybackService;

    public PlaybackConfigController(PlaybackConfigService configService,
                                     SonosPlaybackService sonosPlaybackService,
                                     SpotifyPlaybackService spotifyPlaybackService) {
        this.configService = configService;
        this.sonosPlaybackService = sonosPlaybackService;
        this.spotifyPlaybackService = spotifyPlaybackService;
    }

    @GetMapping
    public PlaybackConfig getConfig() {
        return configService.getConfig(resolveCurrentUserId());
    }

    @PutMapping
    public PlaybackConfig updateConfig(@RequestBody PlaybackConfig config) {
        return configService.updateConfig(resolveCurrentUserId(), config);
    }

    @PatchMapping("/services/sonos")
    public PlaybackConfig toggleSonos(@RequestBody Map<String, Boolean> body) {
        boolean enabled = body.getOrDefault("enabled", true);
        return configService.toggleSonos(resolveCurrentUserId(), enabled);
    }

    @PatchMapping("/services/spotify")
    public ResponseEntity<?> toggleSpotify(@RequestBody Map<String, Boolean> body) {
        boolean enabled = body.getOrDefault("enabled", true);
        try {
            PlaybackConfig config = configService.toggleSpotify(resolveCurrentUserId(), enabled);
            return ResponseEntity.ok(config);
        } catch (IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", e.getMessage()));
        }
    }

    @GetMapping("/devices")
    public List<PlaybackDevice> getDevices() {
        return configService.getAvailableDevices(resolveCurrentUserId());
    }

    @GetMapping("/households")
    public List<Map<String, String>> getHouseholds() {
        return configService.getHouseholds(resolveCurrentUserId());
    }

    @PatchMapping("/household")
    public PlaybackConfig setHousehold(@RequestBody Map<String, String> body) {
        String householdId = body.get("householdId");
        return configService.setHousehold(resolveCurrentUserId(), householdId);
    }

    @PostMapping("/test-playback")
    public ResponseEntity<?> testPlayback(@RequestBody Map<String, Object> body) {
        String type = (String) body.getOrDefault("type", "CLASSIC_FM");
        List<String> deviceIds = resolveDeviceIds(body);
        String streamId = (String) body.getOrDefault("streamId", "classicfm");
        String playlistId = (String) body.get("playlistId");
        int volume = body.containsKey("volume") ? ((Number) body.get("volume")).intValue() : 30;

        if (deviceIds.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("error", "deviceId or deviceIds required"));
        }

        Long userId = resolveCurrentUserId();
        PlaybackConfig config = configService.getConfig(userId);

        // Load Sonos credentials
        if (config.getSonosRefreshToken() != null) {
            sonosPlaybackService.setRefreshToken(config.getSonosRefreshToken());
        }
        if (config.getSonosHouseholdId() != null) {
            sonosPlaybackService.setHouseholdId(config.getSonosHouseholdId());
        }

        PlaybackService service;
        PlaybackSource source;
        if ("SPOTIFY".equalsIgnoreCase(type)) {
            service = spotifyPlaybackService;
            source = new PlaybackSource.Playlist(playlistId);
        } else {
            service = sonosPlaybackService;
            Map<String, String> streams = Map.of(
                    "classicfm", "http://media-ice.musicradio.com/ClassicFMMP3",
                    "classicfm-calm", "http://media-ice.musicradio.com/ClassicFMCalmMP3",
                    "classicfm-movies", "http://media-ice.musicradio.com/ClassicFMMoviesMP3"
            );
            String url = streams.getOrDefault(streamId, streamId);
            source = new PlaybackSource.Stream(url);
        }

        try {
            service.startPlayback(source, deviceIds);
            service.setVolume(deviceIds, volume);
            return ResponseEntity.ok(Map.of("status", "playing"));
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(Map.of("error", e.getMessage() != null ? e.getMessage() : "Playback failed"));
        }
    }

    @PostMapping("/test-volume")
    public ResponseEntity<?> testVolume(@RequestBody Map<String, Object> body) {
        List<String> deviceIds = resolveDeviceIds(body);
        String deviceType = (String) body.getOrDefault("deviceType", "SONOS");
        int volume = body.containsKey("volume") ? ((Number) body.get("volume")).intValue() : 30;

        if (deviceIds.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("error", "deviceId or deviceIds required"));
        }

        Long userId = resolveCurrentUserId();
        PlaybackConfig config = configService.getConfig(userId);

        if (config.getSonosRefreshToken() != null) {
            sonosPlaybackService.setRefreshToken(config.getSonosRefreshToken());
        }
        if (config.getSonosHouseholdId() != null) {
            sonosPlaybackService.setHouseholdId(config.getSonosHouseholdId());
        }

        PlaybackService service = "SPOTIFY".equalsIgnoreCase(deviceType)
                ? spotifyPlaybackService : sonosPlaybackService;

        try {
            service.setVolume(deviceIds, volume);
            return ResponseEntity.ok(Map.of("status", "ok", "volume", volume));
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(Map.of("error", e.getMessage() != null ? e.getMessage() : "Volume set failed"));
        }
    }

    @PostMapping("/test-pause")
    public ResponseEntity<?> testPause(@RequestBody Map<String, Object> body) {
        List<String> deviceIds = resolveDeviceIds(body);
        String deviceType = (String) body.getOrDefault("deviceType", "SONOS");

        if (deviceIds.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("error", "deviceId or deviceIds required"));
        }

        Long userId = resolveCurrentUserId();
        PlaybackConfig config = configService.getConfig(userId);

        if (config.getSonosRefreshToken() != null) {
            sonosPlaybackService.setRefreshToken(config.getSonosRefreshToken());
        }
        if (config.getSonosHouseholdId() != null) {
            sonosPlaybackService.setHouseholdId(config.getSonosHouseholdId());
        }

        PlaybackService service = "SPOTIFY".equalsIgnoreCase(deviceType)
                ? spotifyPlaybackService : sonosPlaybackService;

        try {
            service.pause(deviceIds);
            return ResponseEntity.ok(Map.of("status", "paused"));
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(Map.of("error", e.getMessage() != null ? e.getMessage() : "Pause failed"));
        }
    }

    @SuppressWarnings("unchecked")
    private List<String> resolveDeviceIds(Map<String, Object> body) {
        // Accept deviceIds (array) or deviceId (single string)
        if (body.containsKey("deviceIds")) {
            Object raw = body.get("deviceIds");
            if (raw instanceof List<?> list) {
                return list.stream().map(Object::toString).toList();
            }
        }
        String deviceId = (String) body.get("deviceId");
        return deviceId != null ? List.of(deviceId) : List.of();
    }

    Long resolveCurrentUserId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof Long userId) {
            return userId;
        }
        throw new IllegalStateException("No authenticated user");
    }
}
