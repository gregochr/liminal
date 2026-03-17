package org.gregochr.liminal.service;

import org.gregochr.liminal.model.PlaybackDevice;

import java.util.List;

public interface PlaybackService {

    void startPlayback(PlaybackSource source, List<String> deviceIds);

    void setVolume(List<String> deviceIds, int volume);

    int getVolume(List<String> deviceIds);

    boolean isPlaying(List<String> deviceIds);

    void pause(List<String> deviceIds);

    List<PlaybackDevice> getAvailableDevices();
}
