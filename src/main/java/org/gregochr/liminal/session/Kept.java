package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.ResourceState;

import java.util.List;
import java.util.Optional;
import java.util.function.Function;

/** Keeps the levels a part's rooms or light are at, which is what tells a person's change from its own. */
final class Kept {

    private Kept() {
    }

    /** @param seen the state of a resource, as last heard or just read */
    static void rooms(Session session, List<String> rooms, Function<String, Optional<ResourceState>> seen) {
        rooms.forEach(room -> seen.apply(Rooms.path(room)).map(ResourceState::reported)
            .filter(reported -> reported.online() && reported.volume() != null)
            .ifPresent(reported -> session.note(SessionState.music(room), note -> note.level(reported.volume()))));
    }

    static void light(Session session, String path, Function<String, Optional<ResourceState>> seen) {
        level(seen.apply(path)).ifPresent(
            level -> session.note(SessionState.light(path), note -> note.level(level)));
    }

    /** A light's brightness in whole percent, {@link Note#OFF} where it is off, or empty if nothing says either. */
    static Optional<Integer> level(Optional<ResourceState> resource) {
        return resource.map(ResourceState::reported).filter(light -> light.on() != null)
            .map(light -> !light.on() || light.brightness() == null ? Note.OFF : light.brightness().intValue());
    }
}
