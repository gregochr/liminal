package org.gregochr.liminal.session;

import java.util.HashMap;
import java.util.Map;

/**
 * The rooms and lights of a session that are being quietened, and why. It does not change.
 *
 * @param working those a thread is on, each with the reason in force for it
 * @param again what has been asked since that thread last began, which is what it goes round for next
 */
record Stops(Map<String, Reason> working, Map<String, Reason> again) {

    /**
     * Why something is being quietened.
     *
     * @param mode how it is asked
     * @param newer the session that left a room behind, or null
     */
    record Reason(Stopping.Mode mode, Session newer) {

        /**
         * This reason with another on top of it. A later press never weakens a live stop, and a stop on top of a room
         * left behind still knows whom it was left to.
         */
        private Reason then(Reason next) {
            if (next.newer() != null) {
                return next;
            }
            boolean live = mode == Stopping.Mode.LIVE && next.mode() == Stopping.Mode.LATE;
            return new Reason(live ? mode : next.mode(), newer);
        }
    }

    static final Stops NONE = new Stops(Map.of(), Map.of());

    Stops asked(Map<String, Reason> targets) {
        Map<String, Reason> now = new HashMap<>(working);
        Map<String, Reason> next = new HashMap<>(again);
        targets.forEach((target, reason) -> {
            Reason before = now.get(target);
            if (before == null) {
                now.put(target, reason);
                return;
            }
            now.put(target, before.then(reason));
            // What is asked for after this round is taken by itself: this round's live stop ends with it.
            Reason waiting = next.get(target);
            next.put(target, waiting == null ? new Reason(reason.mode(),
                reason.newer() == null ? before.newer() : reason.newer()) : waiting.then(reason));
        });
        return new Stops(Map.copyOf(now), Map.copyOf(next));
    }

    Stops trying(String target) {
        Map<String, Reason> next = new HashMap<>(again);
        next.remove(target);
        return new Stops(working, Map.copyOf(next));
    }

    /** A round is over, the stop landed or given up: the next, if any, is for what was asked during it. */
    Stops done(String target) {
        Map<String, Reason> now = new HashMap<>(working);
        Reason waiting = again.get(target);
        if (waiting == null) {
            now.remove(target);
        } else {
            now.put(target, waiting);
        }
        return new Stops(Map.copyOf(now), again);
    }
}
