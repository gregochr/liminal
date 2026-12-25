package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.CommandResult;
import org.gregochr.liminal.homecontrol.ServiceState;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * What ends a session's music: a sleep's pause, or a wake's last volume. It never overrides a person, so it is sent
 * to a room only while its group is ours, it still plays the favourite, its volume is what liminal last saw of its
 * fade and no other client has stopped it since. Each room is dealt with on its own.
 */
final class EndActions {

    /** How long a sleep's last pause is tried. */
    static final Duration SLEEP_LIMIT = Duration.ofMinutes(30);

    /** How long a wake's end is tried. */
    static final Duration WAKE_LIMIT = Duration.ofMinutes(10);

    private final Session session;
    private final Calls calls;
    private final Instant from;

    EndActions(Session session, Calls calls) {
        this.session = session;
        this.calls = calls;
        this.from = calls.now();
    }

    /** Pauses whatever of these rooms is still the sleep's. */
    void pause(List<String> rooms) {
        run(rooms, null, SLEEP_LIMIT);
    }

    /** Gives each of these rooms the wake's target volume, where its fade was seen. */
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
        // Somebody's act may have ended the fade while nobody looked.
        for (String held : session.state().rooms()) {
            Gap gap = Gap.of(session, SessionState.music(held), calls.ports().sonos(), ServiceKind.SONOS);
            if (gap == Gap.OVER || gap == Gap.UNREAD) {
                return gap == Gap.OVER;
            }
        }
        Optional<ServiceState> fresh = Calls.readable(calls.ports().sonos(), List.of(Rooms.path(room)));
        if (fresh.isEmpty()) {
            return false;
        }
        ServiceState state = fresh.get();
        Rooms.Doing doing = Rooms.doing(state, room, session.favourite());
        // Sound the service does not yet name is looked at again: it names favourites after rooms.
        if (doing == Rooms.Doing.UNNAMED) {
            return false;
        }
        if (leave(state, room, target, doing)) {
            return true;
        }
        Reply reply = calls.send(name, calls.ports().sonos(), Rooms.path(room), () -> send(room, target));
        return reply.settlesAnEnd() || reply.outcome() == Reply.Outcome.ENDED;
    }

    private CommandResult send(String room, Integer target) {
        return target == null ? calls.ports().sonos().pause(room) : calls.ports().sonos().setVolume(room, target);
    }

    /** A sleep's fade goes down: any step of it, seen or not, lies below the last level seen. */
    private static boolean own(Integer volume, Integer seen, Integer target) {
        return seen.equals(volume) || target == null && volume != null && volume < seen;
    }

    private static boolean nothingToSet(ServiceState state, String room, Integer target, Integer seen) {
        return seen == null || !Rooms.online(state, room) || target.equals(Rooms.volume(state, room));
    }

    private boolean leave(ServiceState state, String room, Integer target, Rooms.Doing doing) {
        if (!Rooms.ours(state, room, session.state().rooms()) || doing == Rooms.Doing.OTHER) {
            return true;
        }
        Integer volume = Rooms.volume(state, room);
        Integer seen = session.note(SessionState.music(room)).level();
        if (seen != null && Rooms.online(state, room) && !own(volume, seen, target)) {
            return true;
        }
        // A level belongs to a fade: with none seen there is none to send, and an offline room is left as it is.
        if (target != null && nothingToSet(state, room, target, seen)) {
            return true;
        }
        if (target == null && doing == Rooms.Doing.SILENT) {
            return true;
        }
        return Persons.since(calls.ports().sonos(), state, List.of(room), from);
    }
}
