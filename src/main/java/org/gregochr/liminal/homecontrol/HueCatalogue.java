package org.gregochr.liminal.homecontrol;

import java.util.List;

/**
 * What hue-service has discovered, as far as liminal uses it.
 *
 * @param rooms the rooms
 * @param zones the zones
 */
public record HueCatalogue(List<Group> rooms, List<Group> zones) {

    /** Copies the lists. */
    public HueCatalogue {
        rooms = List.copyOf(rooms);
        zones = List.copyOf(zones);
    }

    /**
     * A room or a zone.
     *
     * @param key its key
     * @param id its hashed id
     * @param name its name
     * @param lights the keys of its lights
     * @param pinned whether the key survives a rename
     */
    public record Group(String key, String id, String name, List<String> lights, boolean pinned) {

        /** Copies the list. */
        public Group {
            lights = List.copyOf(lights);
        }
    }
}
