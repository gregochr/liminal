package org.gregochr.liminal.service.settings;

import java.util.List;

/**
 * What {@code GET /api/catalogue} answers. Where {@code available} is false the lists are empty.
 *
 * @param sonos what sonos-service offers
 * @param hue what hue-service offers
 */
public record CatalogueView(Sonos sonos, Hue hue) {

    /** Rooms, and the favourites that are radio stations that can be played. */
    public record Sonos(boolean available, List<Room> rooms, List<Favourite> favourites) {
    }

    /** A room; {@code volumeCap} may be null. */
    public record Room(String key, String name, Integer volumeCap, boolean pinned) {
    }

    /** A favourite. */
    public record Favourite(String key, String name, boolean pinned) {
    }

    /** Hue rooms and zones. */
    public record Hue(boolean available, List<HueRoom> rooms, List<Zone> zones) {
    }

    /** A Hue room. */
    public record HueRoom(String resource, String name, boolean pinned) {
    }

    /** A Hue zone; {@code rooms} are the resources it may not be chosen with. */
    public record Zone(String resource, String name, boolean pinned, List<String> rooms) {
    }
}
