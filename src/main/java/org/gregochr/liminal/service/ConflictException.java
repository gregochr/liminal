package org.gregochr.liminal.service;

/** A request that cannot be done as things stand; answered with 409 and the message, which is for a person. */
public class ConflictException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** A refusal with a sentence for a person. */
    public ConflictException(String message) {
        super(message);
    }
}
