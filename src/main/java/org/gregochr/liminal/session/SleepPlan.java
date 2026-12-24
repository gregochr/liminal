package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.HueGroup;

import java.util.List;

/**
 * A sleep session's input.
 *
 * @param userId whose it is
 * @param rooms the Sonos rooms, the coordinator first; empty when Sonos is off
 * @param favourite the favourite's key
 * @param hueGroups the Hue rooms and zones; empty when Hue is off
 * @param minutes how long the fade lasts
 * @param curve the Sonos curve, {@code linear} or {@code logarithmic}
 */
public record SleepPlan(long userId, List<String> rooms, String favourite, List<HueGroup> hueGroups, int minutes,
        String curve) implements SessionPlan {

    /** Copies the lists. */
    public SleepPlan {
        rooms = List.copyOf(rooms);
        hueGroups = List.copyOf(hueGroups);
        if (minutes <= 0) {
            throw new IllegalArgumentException("A sleep lasts at least a minute");
        }
    }
}
