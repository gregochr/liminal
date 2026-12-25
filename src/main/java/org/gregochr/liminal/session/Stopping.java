package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.CommandResult;
import org.gregochr.liminal.homecontrol.Contained;
import org.gregochr.liminal.homecontrol.HueGroup;
import org.gregochr.liminal.homecontrol.ResourceState;
import org.gregochr.liminal.homecontrol.ServiceState;
import org.gregochr.liminal.model.SavedSession;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * Sends a stop's calls, one thread for each room and group and never two, until they have landed. Only a positive
 * answer, that other music plays, that the group is not ours or that it is quiet, drops a stop.
 */
final class Stopping {

    private static final Logger LOG = LoggerFactory.getLogger(Stopping.class);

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
        SOUNDING, QUIET, OTHER_MUSIC, REGROUPED,
        /** Not sure: it is read again. */
        UNSURE,
        /** The service could not be read. */
        UNREAD
    }

    private final Session session;
    private final Calls calls;

    Stopping(Session session) {
        this.session = session;
        this.calls = new Calls(session);
    }

    /** Quietens a light that no thread is yet on; one that has a thread is asked for once more. */
    void light(HueGroup group) {
        String name = SessionState.light(group.path());
        if (session.ask(Map.of(name, new Stops.Reason(Mode.LIVE, null))).contains(name)) {
            work(name, ignored -> { });
        }
    }

    /**
     * Starts the thread for a target that has been counted. Should there be none to be had, or should it fail, the
     * user is told, whoever waits is answered, and the target is free for a later press.
     */
    void work(String name, Consumer<StopOutcome> heard) {
        if (!Spawner.tryStart(session.ports().spawner(), session.id().musicKey() + " stop " + name,
                () -> contained(name, heard))) {
            gaveUp(name, heard);
            session.quietingEnded();
        }
    }

    private void contained(String name, Consumer<StopOutcome> heard) {
        Object finished = Contained.call(Executors.callable(() -> quieten(name, heard), Boolean.TRUE), LOG,
            "Something could not be quietened");
        if (finished == null) {
            gaveUp(name, heard);
        }
        session.quietingEnded();
    }

    private void quieten(String name, Consumer<StopOutcome> heard) {
        do {
            session.change(now -> now.with(now.stops().trying(name)));
            StopOutcome outcome = name.startsWith("sonos:")
                ? pause(name.substring("sonos:".length()), heard)
                : darken(HueGroup.parse(name.substring("hue:".length())));
            record(name, outcome);
            heard.accept(outcome);
        } while (session.change(now -> now.with(now.stops().done(name))).stops().again().containsKey(name));
    }

    private void gaveUp(String name, Consumer<StopOutcome> heard) {
        session.change(now -> now.with(now.stops().trying(name).done(name)));
        session.couldNotStop("FAILED", name.startsWith("sonos:") ? "the music"
            : "the lights in " + HueGroup.parse(name.substring("hue:".length())).key(), name);
        heard.accept(StopOutcome.COULD_NOT_STOP);
    }

    /** Keeps what has been dealt with, so that a restart sends only what has not. */
    private void record(String name, StopOutcome outcome) {
        if (session.quiet().stopped()) {
            return;
        }
        if (outcome != StopOutcome.COULD_NOT_STOP) {
            session.quietened(name);
        }
        Stops.Reason reason = session.state().stops().working().get(name);
        boolean dealt = outcome != StopOutcome.COULD_NOT_STOP;
        if (reason.mode() == Mode.LEFTOVER || dealt) {
            session.saved(record -> Records.list(record.getLeftOver())).stream()
                .filter(entry -> entry.startsWith(name + "="))
                .forEach(entry -> session.keep(SavedSession::getLeftOver, SavedSession::setLeftOver, entry, false));
        }
        if (reason.mode() != Mode.LEFTOVER && session.state().stopped() && dealt) {
            session.keep(SavedSession::getLanded, SavedSession::setLanded, name, true);
        }
    }

    private StopOutcome pause(String room, Consumer<StopOutcome> heard) {
        String name = SessionState.music(room);
        Instant asked = calls.now();
        Instant since = calls.tick();
        CommandResult result = null;
        Verdict last = null;
        while (!session.quiet().stopped() && session.state().owns(name)) {
            Stops.Reason why = session.state().stops().working().get(name);
            Mode mode = why.mode();
            Optional<ServiceState> fresh = Calls.readable(calls.ports().sonos(), List.of(Rooms.path(room)));
            Verdict verdict = verdict(fresh, room, mode);
            Optional<StopOutcome> over = over(fresh, room, mode, verdict, result);
            boolean settled = settled(room, verdict, last, result);
            last = verdict;
            if (over.isPresent() && settled) {
                return over.get();
            }
            if (toPause(verdict, mode)) {
                // A pause that was not applied, and a stop taken up after a restart, look for a person's wish first.
                if (chosenSince(fresh, room, wishesFrom(result, asked))) {
                    return StopOutcome.OTHER_MUSIC;
                }
                Optional<CommandResult> answer = calls.stopping(name, () -> calls.ports().sonos().pause(room));
                if (answer.isEmpty()) {
                    break;
                }
                session.paused();
                result = answer.get();
                heard.accept(StopOutcome.STOPPING);
            }
            since = starting(why.newer()) ? calls.tick() : since;
            if (calls.since(since).compareTo(LIMIT) >= 0) {
                session.couldNotStop(mode.name(), "the music", name);
                return StopOutcome.COULD_NOT_STOP;
            }
            calls.await(session.quiet(), AGAIN);
        }
        return StopOutcome.STOPPING;
    }

    /** The state changes after a command's end: a room that was sent a play is quiet when it is seen so twice. */
    private boolean settled(String room, Verdict verdict, Verdict last, CommandResult result) {
        return verdict != Verdict.QUIET || last == Verdict.QUIET || result instanceof CommandResult.Done
            || !session.state().played().contains(room);
    }

    private static boolean toPause(Verdict verdict, Mode mode) {
        return verdict == Verdict.SOUNDING || mode == Mode.LIVE && verdict == Verdict.UNREAD;
    }

    private Instant wishesFrom(CommandResult result, Instant asked) {
        return result instanceof CommandResult.NotApplied ? asked : session.saved(record -> record.getStoppedAt());
    }

    private Verdict verdict(Optional<ServiceState> fresh, String room, Mode mode) {
        return !session.state().calls(SessionState.music(room)).isEmpty() ? Verdict.SOUNDING
            : fresh.map(state -> judge(state, room, mode)).orElse(Verdict.UNREAD);
    }

    /** What the stop of a room has come to, if there is nothing more to send; {@code result} is null before any. */
    private Optional<StopOutcome> over(Optional<ServiceState> fresh, String room, Mode mode, Verdict verdict,
            CommandResult result) {
        if (result != null && landed(fresh, room, verdict, result)) {
            return Optional.of(StopOutcome.STOPPING);
        }
        return Optional.ofNullable(drop(verdict, reason(room), result != null));
    }

    private boolean chosenSince(Optional<ServiceState> fresh, String room, Instant since) {
        return since != null && fresh
            .filter(state -> Persons.since(calls.ports().sonos(), state, List.of(room), since)).isPresent();
    }

    /** Whether the session that left a room behind is still getting its music going. */
    private static boolean starting(Session newer) {
        return newer != null && newer.musicStartedAt() == null && !newer.settled("music")
            && newer.state().endedAt() == null && !newer.halt().stopped();
    }

    /** The newest reason for a room's stop. */
    private Stops.Reason reason(String room) {
        return session.state().stops().working().get(SessionState.music(room));
    }

    private static StopOutcome drop(Verdict verdict, Stops.Reason why, boolean sent) {
        if (verdict == Verdict.OTHER_MUSIC) {
            return StopOutcome.OTHER_MUSIC;
        }
        // A leftover room is still grouped with the taken ones until the newer session has regrouped them.
        if (verdict == Verdict.REGROUPED && why.mode() != Mode.LEFTOVER && why.newer() == null) {
            return StopOutcome.REGROUPED;
        }
        return verdict == Verdict.QUIET && !sent ? StopOutcome.QUIET : null;
    }

    private Verdict judge(ServiceState state, String room, Mode mode) {
        Rooms.Doing doing = Rooms.doing(state, room, session.favourite());
        if (doing == Rooms.Doing.OFFLINE) {
            return session.state().played().contains(room) ? Verdict.UNSURE : Verdict.QUIET;
        }
        if (!Rooms.ours(state, room, session.state().rooms())) {
            return Verdict.REGROUPED;
        }
        if (Rooms.transitioning(state, room)) {
            return mode == Mode.LIVE ? Verdict.SOUNDING : Verdict.UNSURE;
        }
        if (doing == Rooms.Doing.OTHER) {
            return Verdict.OTHER_MUSIC;
        }
        return doing == Rooms.Doing.OURS || faded(state, room) || unnameable(room, doing, mode) ? Verdict.SOUNDING
            : silent(state, room, doing);
    }

    /**
     * Sound with no name, in a room we sent a play to, while the service lists no favourites to name it by: somebody
     * pressing Stop asks for silence.
     */
    private boolean unnameable(String room, Rooms.Doing doing, Mode mode) {
        return mode == Mode.LIVE && doing == Rooms.Doing.UNNAMED && session.state().played().contains(room)
            && !Rooms.tellsNames(calls.ports().sonos());
    }

    /** Not to be taken as quiet: a play we sent is still to run, or the service cannot yet name what sounds. */
    private Verdict silent(ServiceState state, String room, Rooms.Doing doing) {
        boolean coming = session.state().played().contains(room) && state.resource(Rooms.path(room))
            .filter(resource -> resource.pendingCommandId() != null).isPresent();
        return doing == Rooms.Doing.UNNAMED || coming ? Verdict.UNSURE : Verdict.QUIET;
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

    private StopOutcome darken(HueGroup group) {
        String key = session.id().lightsKey();
        String name = SessionState.light(group.path());
        boolean off = session.id().kind() == SessionKind.SLEEP;
        Instant since = calls.tick();
        while (!session.quiet().stopped() && session.state().owns(name)) {
            Optional<ResourceState> shown = calls.ports().hue().state()
                .flatMap(state -> state.resource(group.path()));
            Optional<Integer> level = Kept.level(shown);
            if (off && theirs(name, level, shown, key)) {
                break;
            }
            Optional<CommandResult> result = calls.stopping(name,
                () -> off ? calls.ports().hue().off(group) : calls.ports().hue().deleteRamp(group, key));
            if (result.isEmpty() || session.quiet().stopped()) {
                break;
            }
            if (quietened(result.get(), group, name, level)) {
                break;
            }
            if (calls.since(since).compareTo(LIMIT) >= 0) {
                session.couldNotStop(Mode.LIVE.name(), "the lights in " + group.key(), name);
                return StopOutcome.COULD_NOT_STOP;
            }
            calls.await(session.quiet(), AGAIN);
        }
        return StopOutcome.STOPPING;
    }

    /** Only an off can undo what a person has since set, and only once our own fade has left the light. */
    private boolean theirs(String name, Optional<Integer> level, Optional<ResourceState> shown, String key) {
        return setSince(name, level) && !shown.filter(now -> ramping(now, key)).isPresent();
    }

    private boolean quietened(CommandResult result, HueGroup group, String name, Optional<Integer> level) {
        if (result instanceof CommandResult.NotApplied) {
            level.ifPresent(seen -> session.unapplied().put(name, seen));
        }
        return result instanceof CommandResult.Done && still(group, session.id().lightsKey());
    }

    private boolean setSince(String name, Optional<Integer> level) {
        Integer refused = session.unapplied().get(name);
        return refused != null && level.filter(now -> now > refused).isPresent();
    }

    /** Whether nothing more is on its way to a light, and no fade of this session is on it. */
    private boolean still(HueGroup group, String key) {
        return calls.ports().hue().state().flatMap(state -> state.resource(group.path()))
            .filter(now -> now.pendingCommandId() == null && !ramping(now, key)).isPresent();
    }
}
