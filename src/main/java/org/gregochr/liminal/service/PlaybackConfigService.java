package org.gregochr.liminal.service;

import lombok.extern.slf4j.Slf4j;
import org.gregochr.liminal.model.HueDevice;
import org.gregochr.liminal.model.PlaybackConfig;
import org.gregochr.liminal.model.PlaybackDevice;
import org.gregochr.liminal.model.User;
import org.gregochr.liminal.repository.PlaybackConfigRepository;
import org.gregochr.liminal.repository.UserRepository;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.StringJoiner;

/** Reads and changes a user's playback settings, and lists the devices they can pick. */
@Service
@Slf4j
public class PlaybackConfigService {

    /** A settings change can touch many fields, so its log line is allowed more than the default cap. */
    private static final int DIFF_LOG_LENGTH = 1000;

    private final PlaybackConfigRepository configRepository;
    private final UserRepository userRepository;
    private final SonosPlaybackService sonosPlaybackService;
    private final SpotifyPlaybackService spotifyPlaybackService;
    private final HueService hueService;

    /** Creates the service with the settings store and the Sonos, Spotify and Hue services. */
    public PlaybackConfigService(PlaybackConfigRepository configRepository,
                                 UserRepository userRepository,
                                 SonosPlaybackService sonosPlaybackService,
                                 SpotifyPlaybackService spotifyPlaybackService,
                                 HueService hueService) {
        this.configRepository = configRepository;
        this.userRepository = userRepository;
        this.sonosPlaybackService = sonosPlaybackService;
        this.spotifyPlaybackService = spotifyPlaybackService;
        this.hueService = hueService;
    }

    /** The user's config if there is one; unlike {@link #getConfig} an absent config is not an error. */
    public Optional<PlaybackConfig> findConfig(Long userId) {
        return configRepository.findByUserId(userId);
    }

    /** Returns the user's playback settings. */
    public PlaybackConfig getConfig(Long userId) {
        return configRepository.findByUserId(userId)
                .orElseThrow(() -> new IllegalArgumentException("No PlaybackConfig found for user " + userId));
    }

    /** Applies the changes in {@code updated} to the user's settings and logs what changed. */
    public PlaybackConfig updateConfig(Long userId, PlaybackConfig updated) {
        PlaybackConfig existing = getConfig(userId);
        String username = resolveUsername(userId);

        StringJoiner changes = new StringJoiner(", ");
        if (changed(existing.getWakeServiceType(), updated.getWakeServiceType())) {
            changes.add("wakeService " + existing.getWakeServiceType() + "→" + updated.getWakeServiceType());
        }
        if (changed(existing.getWakeStreamId(), updated.getWakeStreamId())) {
            changes.add("wakeStream " + existing.getWakeStreamId() + "→" + updated.getWakeStreamId());
        }
        if (changed(existing.getWakePlaylistId(), updated.getWakePlaylistId())) {
            changes.add("wakePlaylist " + existing.getWakePlaylistId() + "→" + updated.getWakePlaylistId());
        }
        if (changed(existing.getSleepServiceType(), updated.getSleepServiceType())) {
            changes.add("sleepService " + existing.getSleepServiceType() + "→" + updated.getSleepServiceType());
        }
        if (changed(existing.getSleepStreamId(), updated.getSleepStreamId())) {
            changes.add("sleepStream " + existing.getSleepStreamId() + "→" + updated.getSleepStreamId());
        }
        if (changed(existing.getSleepPlaylistId(), updated.getSleepPlaylistId())) {
            changes.add("sleepPlaylist " + existing.getSleepPlaylistId() + "→" + updated.getSleepPlaylistId());
        }
        if (changed(existing.getSonosDeviceIds(), updated.getSonosDeviceIds())) {
            String oldLabel = describeDevices(existing.getSonosDeviceNames(), existing.getSonosDeviceIds());
            String newLabel = describeDevices(updated.getSonosDeviceNames(), updated.getSonosDeviceIds());
            changes.add("sonosDevices " + oldLabel + "→" + newLabel);
        }
        if (changed(existing.getSpotifyDeviceId(), updated.getSpotifyDeviceId())) {
            changes.add("spotifyDevice " + existing.getSpotifyDeviceId() + "→" + updated.getSpotifyDeviceId());
        }
        if (updated.getSleepRampMinutes() != null
                && changed(existing.getSleepRampMinutes(), updated.getSleepRampMinutes())) {
            changes.add("sleepRampMinutes " + existing.getSleepRampMinutes() + "→" + updated.getSleepRampMinutes());
        }
        if (changed(existing.getSleepFadeCurve(), updated.getSleepFadeCurve())) {
            changes.add("sleepFadeCurve " + existing.getSleepFadeCurve() + "→" + updated.getSleepFadeCurve());
        }
        if (changed(existing.getHueBridgeIp(), updated.getHueBridgeIp())) {
            changes.add("hueBridgeIp " + existing.getHueBridgeIp() + "→" + updated.getHueBridgeIp());
        }
        if (changed(existing.getHueRoomIds(), updated.getHueRoomIds())) {
            String oldLabel = describeDevices(existing.getHueRoomNames(), existing.getHueRoomIds());
            String newLabel = describeDevices(updated.getHueRoomNames(), updated.getHueRoomIds());
            changes.add("hueRooms " + oldLabel + "→" + newLabel);
        }

        // An omitted field leaves the stored value alone.
        //
        // This used to be applied to three fields (sleepRampMinutes, sleepFadeCurve,
        // hueAppKey) and not the other eleven, so a payload that omitted any of the rest
        // silently cleared it. That is reachable from the UI: every Settings screen sends
        // {...cfg} with a couple of fields overridden, so a stale screen — or one whose
        // config load failed — wipes whatever it does not know about. Clearing wakeStreamId
        // removes the wake-up stream selection, which is a reliability defect rather than a
        // cosmetic one.
        //
        // "null means leave unchanged" is safe for every field here because nothing is
        // cleared by sending null: deselecting devices or rooms sends an empty list, and Hue
        // and Spotify are switched off through their own toggle endpoints.
        setIfPresent(updated.getWakeServiceType(), existing::setWakeServiceType);
        setIfPresent(updated.getWakeStreamId(), existing::setWakeStreamId);
        setIfPresent(updated.getWakePlaylistId(), existing::setWakePlaylistId);
        setIfPresent(updated.getSleepServiceType(), existing::setSleepServiceType);
        setIfPresent(updated.getSleepStreamId(), existing::setSleepStreamId);
        setIfPresent(updated.getSleepPlaylistId(), existing::setSleepPlaylistId);
        setIfPresent(updated.getSonosDeviceIds(), existing::setSonosDeviceIds);
        setIfPresent(updated.getSonosDeviceNames(), existing::setSonosDeviceNames);
        setIfPresent(updated.getSpotifyDeviceId(), existing::setSpotifyDeviceId);
        setIfPresent(updated.getSleepRampMinutes(), existing::setSleepRampMinutes);
        setIfPresent(updated.getSleepFadeCurve(), existing::setSleepFadeCurve);
        setIfPresent(updated.getHueBridgeIp(), existing::setHueBridgeIp);
        setIfPresent(updated.getHueAppKey(), existing::setHueAppKey);
        setIfPresent(updated.getHueRoomIds(), existing::setHueRoomIds);
        setIfPresent(updated.getHueRoomNames(), existing::setHueRoomNames);

        PlaybackConfig saved = configRepository.save(existing);
        String diff = changes.length() > 0 ? changes.toString() : "no changes";
        log.info("Config updated — user={}, changed: {}", username, LogSafe.value(diff, DIFF_LOG_LENGTH));
        return saved;
    }

    /**
     * Applies a value only when the caller supplied one.
     *
     * <p>The whole-object PUT cannot distinguish "absent" from "explicitly null" — both
     * arrive as null — so the endpoint treats them the same and never clears on null. A
     * partial-update DTO with {@code JsonNullable} would separate the two, and is the real
     * fix for entities being used as the wire format; it is not needed for correctness here
     * because no field is cleared by sending null.
     */
    private static <T> void setIfPresent(T value, java.util.function.Consumer<T> setter) {
        if (value != null) {
            setter.accept(value);
        }
    }

    /** Turns Sonos on or off for the user. */
    public PlaybackConfig toggleSonos(Long userId, boolean enabled) {
        PlaybackConfig config = getConfig(userId);
        config.setSonosEnabled(enabled);
        log.info("Config updated — user={}, changed: sonosEnabled→{}", resolveUsername(userId), enabled);
        return configRepository.save(config);
    }

    /** Turns Spotify on or off for the user. */
    public PlaybackConfig toggleSpotify(Long userId, boolean enabled) {
        PlaybackConfig config = getConfig(userId);

        if (enabled && !config.isSpotifyConnected()) {
            throw new IllegalStateException("Cannot enable Spotify — OAuth not completed. Connect Spotify first.");
        }

        config.setSpotifyEnabled(enabled);
        log.info("Config updated — user={}, changed: spotifyEnabled→{}", resolveUsername(userId), enabled);
        return configRepository.save(config);
    }

    /** Turns Hue on or off for the user. */
    public PlaybackConfig toggleHue(Long userId, boolean enabled) {
        PlaybackConfig config = getConfig(userId);
        if (enabled && !hueService.isConfigured(config)) {
            throw new IllegalStateException("Configure Hue bridge IP and app key first.");
        }
        config.setHueEnabled(enabled);
        log.info("Config updated — user={}, changed: hueEnabled→{}", resolveUsername(userId), enabled);
        return configRepository.save(config);
    }

    /** Lists the Hue rooms available to the user. */
    public List<HueDevice> getHueRooms(Long userId) {
        return hueService.getAvailableRooms(getConfig(userId));
    }

    /** Lists the Sonos households available to the user. */
    public List<Map<String, String>> getHouseholds(Long userId) {
        PlaybackConfig config = getConfig(userId);
        return sonosPlaybackService.getHouseholds(config);
    }

    /** Records the Sonos household the user plays in. */
    public PlaybackConfig setHousehold(Long userId, String householdId, String householdName) {
        PlaybackConfig config = getConfig(userId);
        config.setSonosHouseholdId(householdId);
        config.setSonosHouseholdName(householdName);
        String label = (householdName != null && !householdName.isBlank()) ? householdName : householdId;
        log.info("Config updated — user={}, changed: sonosHousehold→{}", resolveUsername(userId), LogSafe.value(label));
        return configRepository.save(config);
    }

    /** Lists the devices of every service the user has enabled, skipping a service that fails. */
    public List<PlaybackDevice> getAvailableDevices(Long userId) {
        PlaybackConfig config = getConfig(userId);
        List<PlaybackDevice> devices = new ArrayList<>();

        if (config.isSonosEnabled()) {
            try {
                devices.addAll(sonosPlaybackService.getAvailableDevices(config));
            } catch (Exception e) {
                log.warn("Failed to fetch Sonos devices: {}", e.getMessage());
            }
        }

        if (config.isSpotifyEnabled()) {
            try {
                devices.addAll(spotifyPlaybackService.getAvailableDevices(config));
            } catch (Exception e) {
                log.warn("Failed to fetch Spotify devices: {}", e.getMessage());
            }
        }

        return devices;
    }

    private String resolveUsername(Long userId) {
        return userRepository.findById(userId)
                .map(User::getUsername)
                .orElse("user-" + userId);
    }

    private boolean changed(Object oldVal, Object newVal) {
        return !Objects.equals(oldVal, newVal);
    }

    private String describeDevices(List<String> names, List<String> ids) {
        if (names != null && !names.isEmpty()) {
            return names.toString();
        }
        if (ids != null && !ids.isEmpty()) {
            return ids.toString();
        }
        return "[]";
    }
}
