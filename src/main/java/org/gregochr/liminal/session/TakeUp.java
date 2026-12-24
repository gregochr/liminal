package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.FollowedState;
import org.gregochr.liminal.homecontrol.RampMember;
import org.gregochr.liminal.homecontrol.Reported;
import org.gregochr.liminal.homecontrol.ResourceState;

import java.time.Instant;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/** Makes sessions again from the fades a service is running. */
final class TakeUp {

    private final Registry registry;
    private final Parts parts;
    private final SessionPlans plans;
    private final Tell tell;
    private final Set<ServiceKind> read = EnumSet.noneOf(ServiceKind.class);

    TakeUp(Registry registry, Parts parts, SessionPlans plans, Tell tell) {
        this.registry = registry;
        this.parts = parts;
        this.plans = plans;
        this.tell = tell;
    }

    /** Reads a service's state once, on its first that lists rooms: a service's very first holds only its status. */
    void read(ServiceKind service, FollowedState view) {
        if (view.resources().keySet().stream().noneMatch(path -> path.startsWith("rooms/")) || !read.add(service)) {
            return;
        }
        new TreeMap<>(view.resources()).forEach((resource, state) -> {
            RampMember ramp = state.ramp();
            if (ramp != null) {
                SessionId.parse(service, ramp.rampKey())
                    .ifPresent(id -> takeUp(id, new Found(service, resource, state, view.epoch())));
            }
        });
    }

    private record Found(ServiceKind service, String resource, ResourceState state, String epoch) {
    }

    private void takeUp(SessionId id, Found found) {
        Session session = registry.find(id).orElse(null);
        if (session == null) {
            session = plan(id).map(plan -> new Session(id, plan, tell)).orElse(null);
            if (session == null || registry.taken(session)) {
                return;
            }
            session.markAdopted();
            registry.add(session);
            Session made = session;
            tell.screens(screens -> screens.started(made.view()));
        } else if (!session.adopted() || session.over()) {
            // It was started in this run, or has ended: all of it is already known.
            return;
        }
        if (found.service() == ServiceKind.SONOS) {
            session.use(rooms(session, found));
        }
        parts.takeUp(session, found.service(), found.resource(), found.state().ramp(), found.epoch());
    }

    private Optional<SessionPlan> plan(SessionId id) {
        return id.kind() == SessionKind.SLEEP
            ? plans.sleep(id.ownerId()).map(SessionPlan.class::cast)
            : plans.wake(id.ownerId(), Instant.ofEpochSecond(id.startedAt())).map(SessionPlan.class::cast);
    }

    /**
     * The rooms of a fade found running, its own first. Where the group holds a room that was not chosen, the chosen
     * ones are kept instead, so the check before any fallback sees the difference and sends nothing.
     */
    private static List<String> rooms(Session session, Found found) {
        String room = found.resource().substring("rooms/".length());
        List<String> members = Optional.ofNullable(found.state().reported()).map(Reported::members)
            .orElse(List.of(room));
        LinkedHashSet<String> rooms = new LinkedHashSet<>();
        rooms.add(room);
        rooms.addAll(session.plan().rooms().containsAll(members) ? members : session.plan().rooms());
        return List.copyOf(rooms);
    }
}
