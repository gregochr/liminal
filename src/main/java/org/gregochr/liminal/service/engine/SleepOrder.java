package org.gregochr.liminal.service.engine;

import java.util.List;

/**
 * A sleep to be started.
 *
 * @param userId whose it is
 * @param rooms the Sonos room keys, the coordinator first; empty when Sonos is off
 * @param favourite the favourite's key, or null when Sonos is off
 * @param hueGroups the Hue resources; empty when Hue is off
 * @param minutes how long the fade lasts
 * @param curve {@code linear} or {@code logarithmic}
 */
public record SleepOrder(long userId, List<String> rooms, String favourite, List<String> hueGroups, int minutes,
        String curve) {

    /** Copies the lists. */
    public SleepOrder {
        rooms = List.copyOf(rooms);
        hueGroups = List.copyOf(hueGroups);
    }
}
