package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.CommandResult;
import org.gregochr.liminal.homecontrol.HueGroup;
import org.gregochr.liminal.homecontrol.Reported;
import org.gregochr.liminal.homecontrol.ResourceState;
import org.gregochr.liminal.homecontrol.ServiceReads;
import org.gregochr.liminal.homecontrol.ServiceState;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.function.BiPredicate;
import java.util.function.Supplier;

/**
 * A stop's calls to one room or group, repeated until they have landed. It runs on its own thread, and again on a
 * thread that finds its session stopped; it ceases at once if the session is dropped.
 */
final class StopCalls implements Runnable {

    static final Duration LIMIT = Duration.ofSeconds(60);

    private static final Duration AGAIN = Duration.ofSeconds(2);

    /**
     * What one stop sends and how it is seen to have landed.
     *
     * @param what names it to the user
     * @param reads the service
     * @param resource the resource's path, asked for on each try
     * @param call the call
     * @param landed whether a fresh state shows it done, given the call's result
     */
    record Target(String what, ServiceReads reads, Supplier<String> resource, Supplier<CommandResult> call,
            BiPredicate<CommandResult, ResourceState> landed) {
    }

    private final Session session;
    private final Calls calls;
    private final Target target;

    StopCalls(Session session, Calls calls, Target target) {
        this.session = session;
        this.calls = calls;
        this.target = target;
    }

    @Override
    public void run() {
        Instant giveUp = calls.now().plus(LIMIT);
        while (!session.quiet().stopped() && !landed()) {
            if (!calls.now().isBefore(giveUp)) {
                session.couldNotStop(target.what());
                return;
            }
            calls.rest(session.quiet(), AGAIN);
        }
    }

    private boolean landed() {
        CommandResult result = target.call().get();
        if (session.quiet().stopped()) {
            return true;
        }
        Optional<ServiceState> fresh = target.reads().state();
        return fresh.flatMap(state -> state.resource(target.resource().get()))
            .filter(resource -> resource.pendingCommandId() == null && target.landed().test(result, resource))
            .isPresent();
    }

    /** A pause has landed when it succeeded, or the room is not playing, and no ramp of this session is left. */
    static Target pause(Session session, SessionPorts ports) {
        Supplier<String> room = () -> Rooms.path(session.rooms().get(0));
        return new Target("the music", ports.sonos(), room, () -> ports.sonos().pause(session.rooms().get(0)),
            (result, resource) -> without(resource, session.id().musicKey())
                && (result instanceof CommandResult.Done || silent(resource.reported())));
    }

    /** A sleep's stop turns the lights off; a wake's cancels its ramp and leaves them as they are. */
    static Target lights(Session session, SessionPorts ports, HueGroup group) {
        String key = session.id().lightsKey();
        Supplier<CommandResult> call = session.id().kind() == SessionKind.SLEEP
            ? () -> ports.hue().off(group) : () -> ports.hue().deleteRamp(group, key);
        return new Target("the lights in " + group.key(), ports.hue(), group::path, call,
            (result, resource) -> result instanceof CommandResult.Done && without(resource, key));
    }

    private static boolean without(ResourceState resource, String key) {
        return resource.ramp() == null || !key.equals(resource.ramp().rampKey());
    }

    private static boolean silent(Reported reported) {
        return reported != null && Boolean.TRUE.equals(reported.online()) && !"PLAYING".equals(reported.playback())
            && !"TRANSITIONING".equals(reported.playback());
    }
}
