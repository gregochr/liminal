package org.gregochr.liminal.homecontrol;

import tools.jackson.databind.JsonNode;

/** What the services' JSON reads as, for tests outside this package that hand a follower's view to a session. */
public final class WireStates {

    private WireStates() {
    }

    /**
     * Reads one resource's state as it is read off the wire.
     *
     * @param state the state
     * @return what is read
     */
    public static ResourceState resource(JsonNode state) {
        return WireReader.resource(state);
    }
}
