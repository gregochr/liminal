package org.gregochr.liminal.homecontrol;

import java.util.Map;
import java.util.Optional;

/**
 * Every resource of a service at one moment.
 *
 * @param resources the states by resource path, such as {@code rooms/lounge}
 */
public record ServiceState(Map<String, ResourceState> resources) {

    /** Copies the map, so the state cannot change. */
    public ServiceState {
        resources = Map.copyOf(resources);
    }

    /**
     * One resource.
     *
     * @param path the resource path
     * @return its state, or empty if the service does not list it
     */
    public Optional<ResourceState> resource(String path) {
        return Optional.ofNullable(resources.get(path));
    }
}
