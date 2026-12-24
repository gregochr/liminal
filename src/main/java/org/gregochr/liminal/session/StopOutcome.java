package org.gregochr.liminal.session;

/** What a stop came to, so that the screen or the deck can say. */
public enum StopOutcome {
    /** The stop's calls are on their way. */
    STOPPING,
    /** There is nothing of that kind to stop. */
    NO_SESSION,
    /** The rooms are quiet. */
    QUIET,
    /** Something else is playing now, which is left alone. */
    OTHER_MUSIC,
    /** Somebody has regrouped the speakers, which are left alone. */
    REGROUPED,
    /** It could not be told or done in time, and the user was told. */
    COULD_NOT_STOP
}
