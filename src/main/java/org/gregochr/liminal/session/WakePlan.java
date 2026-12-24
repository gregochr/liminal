package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.HueGroup;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * A wake session's input.
 *
 * @param userId whose it is
 * @param alarmId the alarm
 * @param firedAt when it fired
 * @param rooms the Sonos rooms, the coordinator first; empty when Sonos is off
 * @param favourite the favourite's key
 * @param hueGroups the Hue rooms and zones; empty when Hue is off
 * @param levels how loud and bright, and how fast
 */
public record WakePlan(long userId, long alarmId, Instant firedAt, List<String> rooms, String favourite,
        List<HueGroup> hueGroups, Levels levels) implements SessionPlan {

    /**
     * How a wake rises.
     *
     * @param start the volume and brightness it starts at
     * @param target the volume and brightness it ends at
     * @param rampMinutes how long the rise takes; 0 for none
     */
    public record Levels(int start, int target, int rampMinutes) {

        boolean rises() {
            return rampMinutes > 0 && start < target;
        }
    }

    /** Copies the lists. */
    public WakePlan {
        Objects.requireNonNull(firedAt, "firedAt");
        Objects.requireNonNull(levels, "levels");
        rooms = List.copyOf(rooms);
        hueGroups = List.copyOf(hueGroups);
    }
}
