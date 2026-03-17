package org.gregochr.liminal.service;

import org.gregochr.liminal.model.PlaybackConfig;
import org.gregochr.liminal.model.PlaybackDevice;

import java.util.List;

public interface PlaybackService {

    void startPlayback(PlaybackSource source, List<String> deviceIds, PlaybackConfig config);

    void setVolume(List<String> deviceIds, int volume, PlaybackConfig config);

    int getVolume(List<String> deviceIds, PlaybackConfig config);

    boolean isPlaying(List<String> deviceIds, PlaybackConfig config);

    void pause(List<String> deviceIds, PlaybackConfig config);

    List<PlaybackDevice> getAvailableDevices(PlaybackConfig config);
}
