package org.gregochr.liminal.service;

/**
 * What a speaker is doing, as far as we could establish.
 *
 * <p>Three states, not a boolean, because a status check can fail — and a failed check says
 * nothing about the speaker. Collapsing "could not ask" into "not playing" is how a transient
 * API error used to restart a sleeper's music from the top. {@link #UNKNOWN} exists so that
 * callers have to decide, in the open, what to do when they do not know; for recovery logic
 * the only safe answer is nothing.
 *
 * <p>{@link PlaybackService#isPlaying} never returns this; it returns a boolean or throws.
 * The mapping happens at the caller (see {@code SleepService.checkPlayback}) so that the call
 * still goes through the Spring proxy, where the circuit breaker sees the exception.
 */
public enum PlaybackState {
    /** The speaker answered and is playing (or buffering). */
    PLAYING,
    /** The speaker answered and is not playing. The only state that justifies a restart. */
    NOT_PLAYING,
    /** The check itself failed, or was not attempted (breaker open). Say nothing, do nothing. */
    UNKNOWN
}
