package org.gregochr.liminal.service;

import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import org.gregochr.liminal.model.PlaybackConfig;
import org.gregochr.liminal.model.PlaybackDevice;
import org.gregochr.sonos.LiminalSonosClient;
import org.gregochr.sonos.model.SonosCredentials;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

/** Sonos playback for a user's speakers, with a circuit breaker around the calls that reach the cloud. */
@Service
public class SonosPlaybackService implements PlaybackService {

    private final LiminalSonosClient sonosClient;

    /** Creates the service with the Sonos client. */
    public SonosPlaybackService(LiminalSonosClient sonosClient) {
        this.sonosClient = sonosClient;
    }

    @Override
    @CircuitBreaker(name = "sonos")
    public void startPlayback(PlaybackSource source, List<String> deviceIds, PlaybackConfig config) {
        if (!(source instanceof PlaybackSource.Stream stream)) {
            throw new IllegalArgumentException("Sonos only supports Stream sources");
        }
        sonosClient.startStream(stream.url(), deviceIds, toCredentials(config));
    }

    @Override
    @CircuitBreaker(name = "sonos")
    public void setVolume(List<String> deviceIds, int volume, PlaybackConfig config) {
        sonosClient.setVolume(deviceIds, volume, toCredentials(config));
    }

    @Override
    @CircuitBreaker(name = "sonos")
    public int getVolume(List<String> deviceIds, PlaybackConfig config) {
        return sonosClient.getVolumeOrThrow(deviceIds, toCredentials(config));
    }

    @Override
    @CircuitBreaker(name = "sonos")
    public boolean isPlaying(List<String> deviceIds, PlaybackConfig config) {
        return sonosClient.isPlayingOrThrow(deviceIds, toCredentials(config));
    }

    @Override
    @CircuitBreaker(name = "sonos")
    public void pause(List<String> deviceIds, PlaybackConfig config) {
        sonosClient.pause(deviceIds, toCredentials(config));
    }

    @Override
    @CircuitBreaker(name = "sonos")
    public List<PlaybackDevice> getAvailableDevices(PlaybackConfig config) {
        return sonosClient.getDevices(toCredentials(config)).stream()
                .map(d -> PlaybackDevice.builder()
                        .id(d.id())
                        .name(d.name())
                        .room(d.room())
                        .type("SONOS")
                        .active(false)
                        .build())
                .toList();
    }

    /** Lists the Sonos households the user's account can reach. */
    @CircuitBreaker(name = "sonos")
    public List<Map<String, String>> getHouseholds(PlaybackConfig config) {
        return sonosClient.getHouseholds(toCredentials(config)).stream()
                .map(h -> Map.of("id", h.id(), "name", h.name()))
                .toList();
    }

    /** Returns the id of the group the user played on last. */
    @CircuitBreaker(name = "sonos")
    public String getLastGroupId(PlaybackConfig config) {
        return sonosClient.getLastGroupId(toCredentials(config));
    }

    /** Describes a group by the names of its rooms, for logs. */
    public String describeGroup(String groupId) {
        return sonosClient.describeGroup(groupId);
    }

    private SonosCredentials toCredentials(PlaybackConfig config) {
        return new SonosCredentials(config.getSonosRefreshToken(), config.getSonosHouseholdId());
    }
}
