package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.CommandResult;
import org.gregochr.liminal.homecontrol.HueGroup;
import org.gregochr.liminal.homecontrol.ResourceState;
import org.gregochr.liminal.homecontrol.ServiceState;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * Sends a stop's calls, one thread for each room and group and never two, until they have landed. Only a positive
 * answer, that other music plays, that the group is not ours or that it is quiet, drops a stop.
 */
final class Stopping {

    static final Duration LIMIT = Duration.ofSeconds(60);

    private static final Duration AGAIN = Duration.ofSeconds(2);

    /** Why the calls are being sent. */
    enum Mode {
        /** A person stopped a running session. */
        LIVE,
        /** A person stopped a session that had finished its work: only music still its own is paused. */
        LATE,
        /** A newer session took the other rooms: these are paused once they are on their own. */
        LEFTOVER
    }

    /** What a fresh state says about a room. */
    private enum Verdict {
        SOUNDING, QUIET, OTHER_MUSIC, REGROUPED, UNKNOWN
    }

    private final Session session;
    private final Calls calls;

    Stopping(Session session) {
        this.session = session;
        this.calls = new Calls(session);
    }

    /** Sends the calls for one room, telling what the first of them comes to. */
    void music(String room, Mode mode, Consumer<StopOutcome> heard) {
        String name = SessionState.music(room);
        if (session.change(now -> now.stopAsked(name)).stopping().contains(name)) {
            heard.accept(StopOutcome.STOPPING);
            return;
        }
        spawn(name, () -> heard.accept(pause(room, mode, heard)));
    }

    /** Sends the calls for one Hue group: a sleep's lights go off, a wake's stay as they are and stop rising. */
    void light(HueGroup group) {
        String name = SessionState.light(group.path());
        if (!session.change(now -> now.stopAsked(name)).stopping().contains(name)) {
            spawn(name, () -> darken(group));
        }
    }

    /** A stop still working is a part of its session: it is not over until the calls are. */
    private void spawn(String name, Runnable work) {
        session.change(now -> now.enlist(1));
        session.ports().spawner().spawn(session.id().musicKey() + " stop " + name, () -> {
            try {
                do {
                    session.change(now -> now.stopTrying(name));
                    work.run();
                } while (session.change(now -> now.stopDone(name)).again().contains(name));
            } finally {
                session.partEnded();
            }
        });
    }

    private StopOutcome pause(String room, Mode mode, Consumer<StopOutcome> heard) {
        Instant since = calls.tick();
        boolean sent = false;
        CommandResult result = null;
        while (!session.quiet().stopped() && session.state().owns(SessionState.music(room))) {
            Optional<ServiceState> fresh = Calls.readable(calls.ports().sonos(), List.of(Rooms.path(room)));
            boolean calling = session.state().inFlight().containsKey(SessionState.music(room));
            Verdict verdict = calling ? Verdict.SOUNDING
                : fresh.map(state -> judge(state, room, mode)).orElse(Verdict.UNKNOWN);
            if (sent && landed(fresh, room, verdict, result)) {
                return StopOutcome.STOPPING;
            }
            StopOutcome drop = drop(verdict, mode, sent);
            if (drop != null) {
                return drop;
            }
            if (verdict == Verdict.SOUNDING || mode == Mode.LIVE && verdict == Verdict.UNKNOWN) {
                result = calls.ports().sonos().pause(room);
                sent = true;
                heard.accept(StopOutcome.STOPPING);
            }
            if (calls.since(since).compareTo(LIMIT) >= 0) {
                return gaveUp(mode);
            }
            calls.await(session.quiet(), AGAIN);
        }
        return StopOutcome.STOPPING;
    }

    private StopOutcome gaveUp(Mode mode) {
        if (mode != Mode.LEFTOVER) {
            session.couldNotStop("the music");
        }
        return StopOutcome.COULD_NOT_STOP;
    }

    private static StopOutcome drop(Verdict verdict, Mode mode, boolean sent) {
        if (verdict == Verdict.OTHER_MUSIC) {
            return StopOutcome.OTHER_MUSIC;
        }
        // A leftover room is still grouped with the taken ones until the newer session has regrouped them.
        if (verdict == Verdict.REGROUPED && mode != Mode.LEFTOVER) {
            return StopOutcome.REGROUPED;
        }
        return verdict == Verdict.QUIET && !sent ? StopOutcome.QUIET : null;
    }

    private Verdict judge(ServiceState state, String room, Mode mode) {
        if (!Rooms.online(state, room)) {
            return Verdict.QUIET;
        }
        if (!Rooms.ours(state, room, session.state().rooms())) {
            return Verdict.REGROUPED;
        }
        if (Rooms.transitioning(state, room)) {
            return mode == Mode.LIVE ? Verdict.SOUNDING : Verdict.UNKNOWN;
        }
        if (Rooms.sounding(state, room) && !Rooms.favourite(state, room, session.favourite())) {
            return Verdict.OTHER_MUSIC;
        }
        return Rooms.sounding(state, room) || faded(state, room) ? Verdict.SOUNDING : Verdict.QUIET;
    }

    private boolean faded(ServiceState state, String room) {
        return state.resource(Rooms.path(room))
            .filter(resource -> ramping(resource, session.id().musicKey())).isPresent();
    }

    private boolean landed(Optional<ServiceState> fresh, String room, Verdict verdict, CommandResult result) {
        return fresh.flatMap(state -> state.resource(Rooms.path(room)))
            .filter(resource -> resource.pendingCommandId() == null
                && !ramping(resource, session.id().musicKey())
                && (result instanceof CommandResult.Done || verdict == Verdict.QUIET))
            .isPresent();
    }

    private static boolean ramping(ResourceState resource, String key) {
        return resource.ramp() != null && key.equals(resource.ramp().rampKey());
    }

    private void darken(HueGroup group) {
        String key = session.id().lightsKey();
        Instant since = calls.tick();
        while (!session.quiet().stopped() && session.state().owns(SessionState.light(group.path()))) {
            CommandResult result = session.id().kind() == SessionKind.SLEEP
                ? calls.ports().hue().off(group) : calls.ports().hue().deleteRamp(group, key);
            if (session.quiet().stopped()) {
                return;
            }
            Optional<ResourceState> resource = calls.ports().hue().state()
                .flatMap(state -> state.resource(group.path()));
            if (result instanceof CommandResult.Done && resource.filter(now -> now.pendingCommandId() == null
                    && !ramping(now, key)).isPresent()) {
                return;
            }
            if (calls.since(since).compareTo(LIMIT) >= 0) {
                session.couldNotStop("the lights in " + group.key());
                return;
            }
            calls.await(session.quiet(), AGAIN);
        }
    }
}
