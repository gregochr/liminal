package org.gregochr.liminal.service;

public sealed interface PlaybackSource {

    record Playlist(String id) implements PlaybackSource {}

    record Stream(String url) implements PlaybackSource {}
}
