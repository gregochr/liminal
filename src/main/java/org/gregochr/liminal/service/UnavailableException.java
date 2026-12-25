package org.gregochr.liminal.service;

/** Something needed could not be reached; answered with 503 and the message, which is for a person. */
public class UnavailableException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** A failure with a sentence for a person. */
    public UnavailableException(String message) {
        super(message);
    }
}
