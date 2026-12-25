package org.gregochr.liminal.service.push;

/** A push that got no answer. Its message says what kind of failure, and never names the endpoint. */
public class PushException extends Exception {

    private static final long serialVersionUID = 1L;

    /** A failure of the given kind. */
    public PushException(String kind) {
        super(kind);
    }
}
