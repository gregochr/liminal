package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.CommandResult;
import org.gregochr.liminal.homecontrol.ServiceState;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * What ends a session's music: a sleep's pause, or a wake's last volume. It never overrides a person, so it is sent
 * to a room only while its group is ours, it still plays the favourite and its volume is what liminal last saw of its
 * fade. Each room is dealt with on its own.
 */
final class EndActions {

    /** How long a sleep's last pause is tried. */
    static final Duration SLEEP_LIMIT = Duration.ofMinutes(30);

    /** How long a wake's end is tried. */
    static final Duration WAKE_LIMIT = Duration.ofMinutes(10);

    private final Session session;
    private final Calls calls;
    private final Map<String, Integer> seen;

    EndActions(Session session, Calls calls, Map<String, Integer> seen) {
        this.session = session;
        this.calls = calls;
        this.seen = seen;
    }

    /** Pauses whatever of these rooms is still the sleep's. */
    void pause(List<String> rooms) {
        run(rooms, null, SLEEP_LIMIT);
    }

    /** Gives each of these rooms the wake's target volume. */
    void volume(List<String> rooms, int target) {
        run(rooms, target, WAKE_LIMIT);
    }

    private void run(List<String> rooms, Integer target, Duration limit) {
        List<String> left = new ArrayList<>(rooms);
        Instant since = calls.tick();
        while (true) {
            left.removeIf(room -> done(room, target));
            if (left.isEmpty()) {
                return;
            }
            if (calls.since(since).compareTo(limit) >= 0) {
                session.alert("Fade did not finish", "liminal could not finish the fade of the music.");
                return;
            }
            if (!calls.rest(Fade.RETRY)) {
                return;
            }
        }
    }

    /** Whether there is nothing more to do for a room, trying once if there is. */
    private boolean done(String room, Integer target) {
        String name = SessionState.music(room);
        if (!session.state().mayAct(name)) {
            return true;
        }
        Optional<ServiceState> fresh = Calls.readable(calls.ports().sonos(), List.of(Rooms.path(room)));
        if (fresh.isEmpty()) {
            return false;
        }
        ServiceState state = fresh.get();
        if (leave(state, room, target)) {
            return true;
        }
        Reply reply = calls.send(name, calls.ports().sonos(), Rooms.path(room), () -> send(room, target));
        return reply.settlesAnEnd() || reply.outcome() == Reply.Outcome.ENDED;
    }

    private CommandResult send(String room, Integer target) {
        return target == null ? calls.ports().sonos().pause(room) : calls.ports().sonos().setVolume(room, target);
    }

    private boolean leave(ServiceState state, String room, Integer target) {
        if (!Rooms.ours(state, room, session.state().rooms())) {
            return true;
        }
        Integer volume = Rooms.volume(state, room);
        boolean changed = seen.containsKey(room) && !Objects.equals(seen.get(room), volume);
        if (target != null && !Rooms.online(state, room)) {
            return true;
        }
        if (changed || Rooms.sounding(state, room)
                && !Rooms.favourite(state, room, session.favourite())) {
            return true;
        }
        return target == null ? Rooms.online(state, room) && !Rooms.sounding(state, room)
            : target.equals(volume) || !Rooms.favourite(state, room, session.favourite());
    }
}
