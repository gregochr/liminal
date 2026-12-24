package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.StopSignal;

import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Everything about a session that changes, as one value: each change is a new one, swapped in in one step, so that
 * starting, stopping, replacing and finishing can happen in any order and never leave half a change behind.
 *
 * <p>Rooms are Sonos room keys and lights are Hue resource paths; a name of "what" in {@code inFlight} or
 * {@code stopping} is either, with {@link #music} or {@link #light} in front, as the two services share paths.
 *
 * @param rooms the rooms that are still this session's, the coordinator first
 * @param lights the Hue groups that are still this session's
 * @param played the rooms a play was sent to, or found playing: what a stop must reach
 * @param stopped a person stopped it
 * @param dropped it is to send nothing at all any more
 * @param parts the pieces of work still running
 * @param endedAt when the last of them ended, or null
 * @param inFlight the calls now on the wire: what each returns by signalling, and every room and light it names
 * @param stopping the targets a stop is now working on
 * @param again the targets to be tried once more, though they seemed done
 */
record SessionState(List<String> rooms, List<String> lights, Set<String> played, boolean stopped, boolean dropped,
        int parts, Instant endedAt, Map<StopSignal, Set<String>> inFlight,
        Set<String> stopping, Set<String> again) {

    static String music(String room) {
        return "sonos:" + room;
    }

    static String light(String path) {
        return "hue:" + path;
    }

    static SessionState of(List<String> rooms, List<String> lights) {
        return new SessionState(List.copyOf(rooms), List.copyOf(lights), Set.of(), false, false, 0, null,
            Map.of(), Set.of(), Set.of());
    }

    /** Whether the session may still do its own work on this. */
    boolean mayAct(String what) {
        return !stopped && !dropped && owns(what);
    }

    boolean owns(String what) {
        return what.startsWith("sonos:") ? rooms.contains(what.substring("sonos:".length()))
            : lights.contains(what.substring("hue:".length()));
    }

    boolean running() {
        return parts > 0;
    }

    /** Running, and nobody has stopped or replaced it. */
    boolean live() {
        return parts > 0 && !stopped && !dropped;
    }

    SessionState enlist(int more) {
        return new SessionState(rooms, lights, played, stopped, dropped, parts + more, endedAt, inFlight, stopping,
            again);
    }

    /** It first ends when its last part does; a late stop's calls do not move that. */
    SessionState partEnded(Instant now) {
        int left = Math.max(0, parts - 1);
        return new SessionState(rooms, lights, played, stopped, dropped, left,
            left == 0 && endedAt == null ? now : endedAt, inFlight, stopping, again);
    }

    /** Was saved as over at that time. */
    SessionState over(Instant when) {
        return new SessionState(rooms, lights, played, stopped, dropped, 0, when, inFlight, stopping, again);
    }

    SessionState stop() {
        return new SessionState(rooms, lights, played, true, dropped, parts, endedAt, inFlight,
            stopping, again);
    }

    SessionState drop() {
        return new SessionState(rooms, lights, played, stopped, true, parts, endedAt, inFlight,
            stopping, again);
    }

    /** A newer session takes some rooms and lights; what is left stays this one's. */
    SessionState take(List<String> takenRooms, List<String> takenLights) {
        List<String> keptRooms = rooms.stream().filter(room -> !takenRooms.contains(room)).toList();
        List<String> keptLights = lights.stream().filter(path -> !takenLights.contains(path)).toList();
        return new SessionState(keptRooms, keptLights, played, stopped, dropped, parts, endedAt,
            inFlight, stopping, again);
    }

    SessionState playing(String room) {
        Set<String> more = new LinkedHashSet<>(played);
        more.add(room);
        return new SessionState(rooms, lights, Set.copyOf(more), stopped, dropped, parts, endedAt,
            inFlight, stopping, again);
    }

    SessionState calling(Set<String> whats, StopSignal returns) {
        Map<StopSignal, Set<String>> more = new HashMap<>(inFlight);
        more.put(returns, whats);
        return new SessionState(rooms, lights, played, stopped, dropped, parts, endedAt,
            Map.copyOf(more), stopping, again);
    }

    SessionState returned(StopSignal returns) {
        Map<StopSignal, Set<String>> less = new HashMap<>(inFlight);
        less.remove(returns);
        return new SessionState(rooms, lights, played, stopped, dropped, parts, endedAt,
            Map.copyOf(less), stopping, again);
    }

    /** The calls on the wire that name this room or light. */
    List<StopSignal> calls(String what) {
        return inFlight.entrySet().stream().filter(call -> call.getValue().contains(what)).map(Map.Entry::getKey)
            .toList();
    }

    /** Asks for a stop of one target: whoever finds it free works on it, and otherwise it is tried once more. */
    SessionState stopAsked(String target) {
        Set<String> working = new HashSet<>(stopping);
        Set<String> once = new HashSet<>(again);
        if (!working.add(target)) {
            once.add(target);
        }
        return new SessionState(rooms, lights, played, stopped, dropped, parts, endedAt, inFlight,
            Set.copyOf(working), Set.copyOf(once));
    }

    /** The stop of one target is about to try again: the request that asked for it is being met. */
    SessionState stopTrying(String target) {
        Set<String> once = new HashSet<>(again);
        once.remove(target);
        return new SessionState(rooms, lights, played, stopped, dropped, parts, endedAt, inFlight,
            stopping, Set.copyOf(once));
    }

    /** A stop has nothing more to do here, unless it was asked for again meanwhile, when it keeps the target. */
    SessionState stopDone(String target) {
        if (again.contains(target)) {
            return this;
        }
        Set<String> working = new HashSet<>(stopping);
        working.remove(target);
        return new SessionState(rooms, lights, played, stopped, dropped, parts, endedAt, inFlight,
            Set.copyOf(working), again);
    }
}
