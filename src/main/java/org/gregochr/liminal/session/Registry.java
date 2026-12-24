package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.HueGroup;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** The sessions there are. No room and no light is ever two sessions' at once. */
final class Registry {

    /** How long after a session ended a stop still pauses the music it left playing. */
    static final Duration STILL_STOPPABLE = Duration.ofHours(1);

    private final List<Session> sessions = new ArrayList<>();

    /**
     * What a newer session took from an older one.
     *
     * @param older the session that lost something
     * @param rooms whether rooms were among it
     */
    record Taken(Session older, boolean rooms) {
    }

    /** Adds a session, which takes the rooms and lights it names from every other. */
    List<Taken> add(Session session) {
        List<String> rooms = session.roomsHeld();
        List<String> lights = session.state().lights();
        List<Taken> taken = new ArrayList<>();
        for (Session other : sessions) {
            SessionState before = other.state();
            boolean sharedRooms = before.rooms().stream().anyMatch(rooms::contains);
            if (sharedRooms || before.lights().stream().anyMatch(lights::contains)) {
                other.change(now -> now.take(rooms, lights));
                session.predecessors().add(other);
                taken.add(new Taken(other, sharedRooms));
            }
        }
        sessions.add(session);
        return taken;
    }

    /** Adds a session read back from the database, which takes nothing: what a later one holds stays that one's. */
    void addOlder(Session session) {
        for (Session other : sessions) {
            List<String> rooms = other.roomsHeld();
            List<String> lights = other.state().lights();
            session.change(now -> now.take(rooms, lights));
        }
        sessions.add(session);
    }

    Optional<Session> find(SessionId id) {
        return sessions.stream().filter(session -> session.id().equals(id)).findFirst();
    }

    List<Session> of(SessionKind kind, long ownerId) {
        return sessions.stream()
            .filter(session -> session.id().kind() == kind && session.id().ownerId() == ownerId).toList();
    }

    List<Session> all() {
        return List.copyOf(sessions);
    }

    /** Forgets the sessions that ended too long ago to be stopped. */
    void forget(Instant now) {
        sessions.removeIf(session -> {
            SessionState state = session.state();
            return !state.running() && state.endedAt() != null
                && !now.isBefore(state.endedAt().plus(STILL_STOPPABLE));
        });
    }
}
