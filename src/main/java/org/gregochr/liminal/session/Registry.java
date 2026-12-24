package org.gregochr.liminal.session;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** The sessions there are: one for each owner and kind, and one in each room. */
final class Registry {

    private final List<Session> sessions = new ArrayList<>();

    /** Adds a session, ending any older one in its rooms; the older one sends nothing more. */
    void add(Session session) {
        List<Session> replaced = sessions.stream().filter(other -> clash(other, session)).toList();
        sessions.removeAll(replaced);
        sessions.add(session);
        replaced.forEach(Session::supersede);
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

    /**
     * Whether a session being made again from a service's state has lost its place: to one started in this run, or to
     * one that started later.
     */
    boolean taken(Session session) {
        return sessions.stream().anyMatch(other -> clash(other, session)
            && (!other.adopted() || other.id().startedAt() > session.id().startedAt()));
    }

    private static boolean clash(Session one, Session other) {
        boolean sameOwner = one.id().kind() == other.id().kind() && one.id().ownerId() == other.id().ownerId();
        return sameOwner || one.plan().rooms().stream().anyMatch(other.plan().rooms()::contains);
    }
}
