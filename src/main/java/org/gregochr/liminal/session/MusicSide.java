package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.CommandResult;
import org.gregochr.liminal.homecontrol.FollowedState;
import org.gregochr.liminal.homecontrol.RampMember;
import org.gregochr.liminal.homecontrol.RampRequest;
import org.gregochr.liminal.homecontrol.Reported;
import org.gregochr.liminal.homecontrol.ServiceReads;
import org.gregochr.liminal.homecontrol.ServiceState;

import java.util.List;
import java.util.Optional;
import java.util.function.BooleanSupplier;

/** The Sonos room, the group's coordinator, that a session's fade runs on. */
final class MusicSide implements RampSide {

    private final Session session;
    private final SessionPorts ports;
    private final BooleanSupplier rejoin;

    MusicSide(Session session, SessionPorts ports, BooleanSupplier rejoin) {
        this.session = session;
        this.ports = ports;
        this.rejoin = rejoin;
    }

    @Override
    public String what() {
        return "the music";
    }

    @Override
    public ServiceReads reads() {
        return ports.sonos();
    }

    @Override
    public FollowedState followed() {
        return ports.followed().apply(ServiceKind.SONOS);
    }

    @Override
    public String resource() {
        return Rooms.path(coordinator());
    }

    @Override
    public CommandResult post(RampRequest ramp) {
        return ports.sonos().startRamp(coordinator(), ramp);
    }

    /** Only the chosen rooms: a fresh state must show the group to be exactly the session's rooms. */
    @Override
    public Check check() {
        Optional<ServiceState> fresh = ports.sonos().state();
        if (fresh.filter(state -> Rooms.online(state, coordinator())).isEmpty()) {
            return Check.UNREADABLE;
        }
        ServiceState state = fresh.orElseThrow();
        return Rooms.grouped(state, coordinator(), Rooms.onlineOf(state, session.rooms()))
            ? Check.CHOSEN : Check.CHANGED;
    }

    /** A sleep's fade ends by pausing; a wake's by every room being at the target volume. */
    @Override
    public List<Action> finish() {
        if (session.plan() instanceof WakePlan wake) {
            return session.rooms().stream().map(room -> new Action(Rooms.path(room),
                () -> ports.sonos().setVolume(room, wake.levels().target()))).toList();
        }
        return List.of(new Action(resource(), () -> ports.sonos().pause(coordinator())));
    }

    @Override
    public boolean rejoin() {
        return rejoin.getAsBoolean();
    }

    @Override
    public void show(RampMember ramp, Reported reported) {
        session.show(view -> new SessionView(view.id(), view.userId(),
            reported == null ? view.volume() : reported.volume(), ramp.startAt(), ramp.endAt(), ramp.failures()));
    }

    private String coordinator() {
        return session.rooms().get(0);
    }
}
