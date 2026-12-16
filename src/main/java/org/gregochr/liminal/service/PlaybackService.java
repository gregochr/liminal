package org.gregochr.liminal.service;

import org.gregochr.liminal.model.PlaybackConfig;
import org.gregochr.liminal.model.PlaybackDevice;

import java.util.List;

/** A service that can play audio on a user's devices: Sonos or Spotify. */
public interface PlaybackService {

    /** Starts playing the source on the devices. */
    void startPlayback(PlaybackSource source, List<String> deviceIds, PlaybackConfig config);

    /** Sets the volume, as a percentage, on the devices. */
    void setVolume(List<String> deviceIds, int volume, PlaybackConfig config);

    /** Reads the current volume, as a percentage, of the devices. */
    int getVolume(List<String> deviceIds, PlaybackConfig config);

    /**
     * Whether the speaker is playing.
     *
     * <p><strong>{@code false} means the speaker answered and is not playing. It never means
     * the check failed</strong> — a failed check throws. That distinction is load-bearing:
     * callers that recover from "not playing" by restarting the music would otherwise restart
     * it on every transient API error, and the circuit breaker, seeing a normal return, would
     * never open however badly the status endpoint was failing.
     *
     * <p>Callers that need a value to act on should catch the exception and treat it as
     * {@link PlaybackState#UNKNOWN}, not as {@code false}.
     *
     * @throws RuntimeException if the speaker could not be asked
     */
    boolean isPlaying(List<String> deviceIds, PlaybackConfig config);

    /** Pauses playback on the devices. */
    void pause(List<String> deviceIds, PlaybackConfig config);

    /** Lists the devices the user can play on. */
    List<PlaybackDevice> getAvailableDevices(PlaybackConfig config);
}
