package org.gregochr.liminal.homecontrol;

import java.util.Optional;

/** The reads {@link Settler} needs of a service. */
public interface ServiceReads {

    /**
     * Reads a fresh state from the service, never a follower's copy.
     *
     * @return the state, or empty if it could not be read
     */
    Optional<ServiceState> state();

    /**
     * Reads where a command has got to.
     *
     * @param commandId the command's id
     * @return what was found
     */
    CommandLookup command(String commandId);
}
