package org.gregochr.liminal.service;

/** Ends the application with an error, so that whatever runs it starts it again. */
@FunctionalInterface
public interface ApplicationExit {

    /** Ends it. */
    void fail();
}
