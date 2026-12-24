package org.gregochr.liminal.homecontrol;

import java.util.Map;
import java.util.Optional;

/**
 * What a follower holds at one moment: the states and the run of the service they came from, as one value, so that a
 * state is never read against the wrong run.
 *
 * @param epoch the service's run, or null before the first snapshot
 * @param resources the states by resource path, such as {@code rooms/lounge}
 */
public record FollowedState(String epoch, Map<String, ResourceState> resources) {

    /** Copies the map, so the value cannot change. */
    public FollowedState {
        resources = Map.copyOf(resources);
    }

    /**
     * One resource.
     *
     * @param path the resource path
     * @return its state, or empty if no snapshot has listed it
     */
    public Optional<ResourceState> resource(String path) {
        return Optional.ofNullable(resources.get(path));
    }
}
