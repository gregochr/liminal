package org.gregochr.liminal.session;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * The rooms and lights of a session that are being quietened, and why. It does not change.
 *
 * @param working those a thread is on, each with the newest reason for it
 * @param again those asked for once more since that thread last began
 */
record Stops(Map<String, Reason> working, Set<String> again) {

    /**
     * Why something is being quietened.
     *
     * @param mode how it is asked
     * @param newer the session that left a room behind, or null
     */
    record Reason(Stopping.Mode mode, Session newer) {
    }

    static final Stops NONE = new Stops(Map.of(), Set.of());

    Stops asked(Map<String, Reason> targets) {
        Map<String, Reason> more = new HashMap<>(working);
        Set<String> once = new HashSet<>(again);
        targets.forEach((target, reason) -> {
            Reason before = more.get(target);
            if (before != null) {
                once.add(target);
            }
            // A stop on top of a room left behind still knows whom it was left to.
            more.put(target, before == null || reason.newer() != null ? reason
                : new Reason(reason.mode(), before.newer()));
        });
        return new Stops(Map.copyOf(more), Set.copyOf(once));
    }

    Stops trying(String target) {
        Set<String> once = new HashSet<>(again);
        once.remove(target);
        return new Stops(working, Set.copyOf(once));
    }

    Stops done(String target) {
        if (again.contains(target)) {
            return this;
        }
        Map<String, Reason> less = new HashMap<>(working);
        less.remove(target);
        return new Stops(Map.copyOf(less), again);
    }
}
