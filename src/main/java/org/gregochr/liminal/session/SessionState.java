package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.StopSignal;

import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Everything about a session that changes, as one value: each change is a new one, swapped in in one step, so that
 * starting, stopping, replacing and finishing can happen in any order and never leave half a change behind.
 *
 * <p>Rooms are Sonos room keys and lights are Hue resource paths; a name of "what" in {@code inFlight} or
 * a stop's target is either, with {@link #music} or {@link #light} in front, as the two services share paths.
 *
 * @param rooms the rooms that are still this session's, the coordinator first
 * @param lights the Hue groups that are still this session's
 * @param played the rooms a play was sent to, or found playing: what a stop must reach
 * @param stopped a person stopped it
 * @param dropped it is to send nothing at all any more
 * @param parts the session's own pieces of work still running: its music and its lights
 * @param quieting the threads still quietening a room or light, which a stop or a newer session started
 * @param endedAt when the last of them ended, or null
 * @param inFlight the calls now on the wire: what each returns by signalling, and every room and light it names
 * @param stops the rooms and lights being quietened
 */
record SessionState(List<String> rooms, List<String> lights, Set<String> played, boolean stopped, boolean dropped,
        int parts, int quieting, Instant endedAt, Map<StopSignal, Set<String>> inFlight,
        Stops stops) {

    static String music(String room) {
        return "sonos:" + room;
    }

    static String light(String path) {
        return "hue:" + path;
    }

    static SessionState of(List<String> rooms, List<String> lights) {
        return new SessionState(List.copyOf(rooms), List.copyOf(lights), Set.of(), false, false, 0, 0, null,
            Map.of(), Stops.NONE);
    }

    /** Whether the session may still do its own work on this. */
    boolean mayAct(String what) {
        return !stopped && !dropped && owns(what);
    }

    boolean owns(String what) {
        return what.startsWith("sonos:") ? rooms.contains(what.substring("sonos:".length()))
            : lights.contains(what.substring("hue:".length()));
    }

    /** Whether anything at all is at work on it, so that it is not over yet. */
    boolean running() {
        return parts > 0 || quieting > 0;
    }

    /**
     * Whether the session is still doing what it was started to do. Quietening is not that: a press on a session that
     * is over stays a late one, however many threads an earlier press set going.
     */
    boolean atWork() {
        return parts > 0;
    }

    /** At work, and nobody has stopped or replaced it. */
    boolean live() {
        return atWork() && !stopped && !dropped;
    }

    SessionState enlist(int more) {
        return counted(parts + more, quieting, endedAt);
    }

    SessionState partEnded(Instant now) {
        return ended(Math.max(0, parts - 1), quieting, now);
    }

    SessionState quietingEnded(Instant now) {
        return ended(parts, Math.max(0, quieting - 1), now);
    }

    /** It first ends when the last of everything does; a late stop's calls do not move that. */
    private SessionState ended(int own, int others, Instant now) {
        return counted(own, others, own == 0 && others == 0 && endedAt == null ? now : endedAt);
    }

    /** Was saved as over at that time: its own parts are, whatever is still being quietened. */
    SessionState over(Instant when) {
        return counted(0, quieting, when);
    }

    private SessionState counted(int own, int others, Instant ended) {
        return new SessionState(rooms, lights, played, stopped, dropped, own, others, ended, inFlight, stops);
    }

    SessionState stop() {
        return new SessionState(rooms, lights, played, true, dropped, parts, quieting, endedAt, inFlight, stops);
    }

    SessionState drop() {
        return new SessionState(rooms, lights, played, stopped, true, parts, quieting, endedAt, inFlight, stops);
    }

    /** A newer session takes some rooms and lights; what is left stays this one's. */
    SessionState take(List<String> takenRooms, List<String> takenLights) {
        List<String> keptRooms = rooms.stream().filter(room -> !takenRooms.contains(room)).toList();
        List<String> keptLights = lights.stream().filter(path -> !takenLights.contains(path)).toList();
        return new SessionState(keptRooms, keptLights, played, stopped, dropped, parts, quieting, endedAt,
            inFlight, stops);
    }

    SessionState playing(String room) {
        Set<String> more = new LinkedHashSet<>(played);
        more.add(room);
        return new SessionState(rooms, lights, Set.copyOf(more), stopped, dropped, parts, quieting, endedAt,
            inFlight, stops);
    }

    SessionState calling(Set<String> whats, StopSignal returns) {
        Map<StopSignal, Set<String>> more = new HashMap<>(inFlight);
        more.put(returns, whats);
        return new SessionState(rooms, lights, played, stopped, dropped, parts, quieting, endedAt,
            Map.copyOf(more), stops);
    }

    SessionState returned(StopSignal returns) {
        Map<StopSignal, Set<String>> less = new HashMap<>(inFlight);
        less.remove(returns);
        return new SessionState(rooms, lights, played, stopped, dropped, parts, quieting, endedAt,
            Map.copyOf(less), stops);
    }

    /** The calls on the wire that name this room or light. */
    List<StopSignal> calls(String what) {
        return inFlight.entrySet().stream().filter(call -> call.getValue().contains(what)).map(Map.Entry::getKey)
            .toList();
    }

    /** Asks for a stop of one target: whoever finds it free works on it, and otherwise it is tried once more. */
    /** Quietens these, with a thread for each that has none yet: all are counted in this one change. */
    SessionState ask(Map<String, Stops.Reason> targets) {
        int more = (int) targets.keySet().stream().filter(target -> !stops.working().containsKey(target)).count();
        return counted(parts, quieting + more, endedAt).with(stops.asked(targets));
    }

    SessionState with(Stops changed) {
        return new SessionState(rooms, lights, played, stopped, dropped, parts, quieting, endedAt, inFlight, changed);
    }
}
