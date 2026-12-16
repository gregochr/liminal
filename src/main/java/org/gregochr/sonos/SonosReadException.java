package org.gregochr.sonos;

/**
 * A Sonos read call got a response, but not one that answers the question.
 *
 * <p>Transport failures and HTTP error statuses surface as Spring's own
 * {@code RestClientException}; this covers the remaining case, where the call succeeded and
 * the body is empty or lacks the field. Unchecked, and not ignored by the {@code sonos}
 * circuit breaker, so it counts as a failure there.
 */
public class SonosReadException extends RuntimeException {

    /** Creates the exception with a message. */
    public SonosReadException(String message) {
        super(message);
    }

    /** Creates the exception with a message and the failure that caused it. */
    public SonosReadException(String message, Throwable cause) {
        super(message, cause);
    }
}
