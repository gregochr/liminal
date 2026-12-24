package org.gregochr.liminal.homecontrol;

import java.util.List;

/**
 * What sonos-service has discovered.
 *
 * @param rooms the rooms
 * @param favourites the favourites
 */
public record SonosCatalogue(List<Room> rooms, List<Favourite> favourites) {

    /** Copies the lists. */
    public SonosCatalogue {
        rooms = List.copyOf(rooms);
        favourites = List.copyOf(favourites);
    }

    /**
     * A room.
     *
     * @param key its key
     * @param id its hashed id
     * @param name its name
     * @param volumeCap its volume maximum, or null
     * @param pinned whether the key survives a rename
     */
    public record Room(String key, String id, String name, Integer volumeCap, boolean pinned) {
    }

    /**
     * A favourite.
     *
     * @param key its key
     * @param id its hashed id
     * @param name its name
     * @param type such as {@code radio} or {@code playlist}
     * @param playable whether the service can play it
     * @param pinned whether the key survives a rename
     */
    public record Favourite(String key, String id, String name, String type, boolean playable, boolean pinned) {
    }
}
