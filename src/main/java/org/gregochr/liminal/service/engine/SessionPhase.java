package org.gregochr.liminal.service.engine;

/** How far a session has got, as the screens show it. */
public enum SessionPhase {

    /** Being got going. */
    STARTING,

    /** Its music or lights are under way. */
    RUNNING,

    /** Somebody stopped it, and the stop has not landed yet. */
    STOPPING,

    /** Over, but still able to be stopped. */
    ENDED;

    /** Whether it is being got going or under way. */
    public boolean live() {
        return this == STARTING || this == RUNNING;
    }
}
