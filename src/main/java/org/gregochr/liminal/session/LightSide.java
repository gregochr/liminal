package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.CommandResult;
import org.gregochr.liminal.homecontrol.FollowedState;
import org.gregochr.liminal.homecontrol.HueGroup;
import org.gregochr.liminal.homecontrol.LightRequest;
import org.gregochr.liminal.homecontrol.RampMember;
import org.gregochr.liminal.homecontrol.RampRequest;
import org.gregochr.liminal.homecontrol.Reported;
import org.gregochr.liminal.homecontrol.ServiceReads;

import java.math.BigDecimal;
import java.util.List;

/** One Hue room or zone that a session's fade runs on. */
final class LightSide implements RampSide {

    private final Session session;
    private final SessionPorts ports;
    private final HueGroup group;

    LightSide(Session session, SessionPorts ports, HueGroup group) {
        this.session = session;
        this.ports = ports;
        this.group = group;
    }

    @Override
    public String what() {
        return "the lights in " + group.key();
    }

    @Override
    public ServiceReads reads() {
        return ports.hue();
    }

    @Override
    public FollowedState followed() {
        return ports.followed().apply(ServiceKind.HUE);
    }

    @Override
    public String resource() {
        return group.path();
    }

    @Override
    public CommandResult post(RampRequest ramp) {
        return ports.hue().startRamp(group, ramp);
    }

    @Override
    public List<Action> finish() {
        if (session.plan() instanceof WakePlan wake) {
            LightRequest light = new LightRequest(true, BigDecimal.valueOf(wake.levels().target()), null, null);
            return List.of(new Action(group.path(), () -> ports.hue().setLight(group, light)));
        }
        return List.of(new Action(group.path(), () -> ports.hue().off(group)));
    }

    /** The music's fade is what the screens show; the lights' only where there is no music. */
    @Override
    public void show(RampMember ramp, Reported reported) {
        if (session.plan().rooms().isEmpty()) {
            session.show(view -> new SessionView(view.id(), view.userId(), view.volume(), ramp.startAt(),
                ramp.endAt(), ramp.failures()));
        }
    }
}
