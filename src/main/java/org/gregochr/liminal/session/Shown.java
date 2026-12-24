package org.gregochr.liminal.session;

import java.time.Instant;

/**
 * A session as the screens show it.
 *
 * @param view its identity and how it goes
 * @param progress how far it has got
 * @param targetVolume what a wake was started with, or null for a sleep
 */
public record Shown(SessionView view, Progress progress, Integer targetVolume) {

    /** How far a session has got. */
    public enum Progress {
        /** Being got going. */
        STARTING,
        /** Its music or lights are under way. */
        RUNNING,
        /** Somebody stopped it, and the stop has not landed yet. */
        STOPPING,
        /** Over, but still able to be stopped. */
        ENDED
    }

    /** When it started, or for a wake when its alarm was due. */
    public Instant startedAt() {
        return Instant.ofEpochSecond(view.id().startedAt());
    }
}
