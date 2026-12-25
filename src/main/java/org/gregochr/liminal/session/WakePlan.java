package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.HueGroup;

import java.time.Duration;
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
 * @param lacking what the owner is to be told is missing from it, once it is started; null if nothing is
 */
public record WakePlan(long userId, long alarmId, Instant firedAt, List<String> rooms, String favourite,
        List<HueGroup> hueGroups, Levels levels, String lacking) implements SessionPlan {

    /** A plan with nothing missing. */
    public WakePlan(long userId, long alarmId, Instant firedAt, List<String> rooms, String favourite,
            List<HueGroup> hueGroups, Levels levels) {
        this(userId, alarmId, firedAt, rooms, favourite, hueGroups, levels, null);
    }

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

        /**
         * How loud and bright the wake is this long after its music started: the start to begin with, and the target
         * past the fade's end. One that does not rise is at the higher of the two from the start.
         */
        int at(Duration since) {
            if (!rises()) {
                return Math.max(start, target);
            }
            long whole = Duration.ofMinutes(rampMinutes).toMillis();
            long gone = Math.max(0, Math.min(since.toMillis(), whole));
            return (int) (start + (target - start) * gone / whole);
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
