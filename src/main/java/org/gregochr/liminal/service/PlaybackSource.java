package org.gregochr.liminal.service;

/** What to play: a playlist or a stream. */
public sealed interface PlaybackSource {

    /** A Spotify playlist, by id. */
    record Playlist(String id) implements PlaybackSource {}

    /** A radio stream, by URL. */
    record Stream(String url) implements PlaybackSource {}
}
