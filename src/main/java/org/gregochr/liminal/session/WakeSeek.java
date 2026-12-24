package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.CommandResult;
import org.gregochr.liminal.homecontrol.ServiceState;
import org.gregochr.liminal.homecontrol.StopSignal;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * The loop that gets a wake's music going, towards a goal read from a fresh state. One dead speaker never silences
 * the others, and a failure is tried again until the deadline.
 */
final class WakeSeek {

    private static final Duration ROUND = Duration.ofSeconds(15);

    private static final Duration LOOK = Duration.ofSeconds(2);

    private static final Duration TO_PLAY = Duration.ofSeconds(20);

    private static final Duration TO_TRANSITION = Duration.ofSeconds(60);

    private static final Duration TRYING = Duration.ofSeconds(60);

    private final Session session;
    private final Calls calls;
    private final WakePlan plan;
    private final WakeGoal goal;
    private boolean toldMissing;
    private boolean ownPlay;
    private Instant playedAt;
    private Instant transitioningSince;

    WakeSeek(Session session, Calls calls, WakeGoal goal) {
        this.session = session;
        this.calls = calls;
        this.plan = (WakePlan) session.plan();
        this.goal = goal;
    }

    /**
     * Seeks the music until it is as it should be.
     *
     * @return false once the deadline has passed, or the session has nothing left to wake
     */
    boolean until(Instant deadline) {
        StopSignal over = new StopSignal();
        watch(over);
        try {
            return seek(deadline);
        } finally {
            over.stop();
        }
    }

    /** Says that it is still trying, however long the call under way takes. */
    private void watch(StopSignal over) {
        session.ports().spawner().spawn(session.id().musicKey() + " watch", () -> {
            if (calls.await(over, TRYING) && !over.stopped() && !session.quiet().stopped()) {
                session.alert("Wake-up still trying", "There is no wake-up music yet. liminal is still trying.");
            }
        });
    }

    private boolean seek(Instant deadline) {
        while (going()) {
            List<String> mine = session.roomsHeld();
            Optional<ServiceState> fresh = Calls.readable(calls.ports().sonos(),
                mine.stream().map(Rooms::path).toList());
            if (fresh.isPresent() && round(fresh.get(), mine)) {
                return going();
            }
            if (!calls.now().isBefore(deadline) && !waiting()) {
                session.alert("Wake-up failed", "liminal could not play your wake-up music.");
                return false;
            }
            calls.rest(waiting() ? LOOK : ROUND);
        }
        return false;
    }

    private boolean going() {
        List<String> mine = session.roomsHeld();
        return !mine.isEmpty() && session.state().mayAct(SessionState.music(mine.get(0)));
    }

    /** A play just answered, or music on its way, is given its time. */
    private boolean waiting() {
        return playedAt != null && calls.since(playedAt).compareTo(TO_PLAY) < 0
            || transitioningSince != null && calls.since(transitioningSince).compareTo(TO_TRANSITION) < 0;
    }

    /** One round: true when the goal is met, otherwise what can bring it nearer is sent. */
    private boolean round(ServiceState state, List<String> mine) {
        List<String> use = Rooms.onlineOf(state, mine);
        tellOfMissing(use);
        if (use.isEmpty()) {
            return false;
        }
        if (goal.met(state, use, mine, ownPlay)) {
            return true;
        }
        String lead = use.get(0);
        boolean coming = Rooms.transitioning(state, lead) && Rooms.favourite(state, lead, plan.favourite());
        transitioningSince = coming ? Optional.ofNullable(transitioningSince).orElse(calls.tick()) : null;
        if (!waiting()) {
            unmuteThenPlay(state, use, mine);
        }
        return false;
    }

    private void tellOfMissing(List<String> use) {
        List<String> missing = plan.rooms().stream().filter(room -> !use.contains(room)).toList();
        if (!missing.isEmpty() && !toldMissing) {
            toldMissing = true;
            session.alert("Wake-up rooms missing", "Not reachable for the wake-up: " + String.join(", ", missing));
        }
    }

    private void unmuteThenPlay(ServiceState state, List<String> use, List<String> mine) {
        for (String room : use) {
            if (Rooms.muted(state, room) && send(room, () -> calls.ports().sonos().unmute(room)).outcome()
                    == Reply.Outcome.ENDED) {
                return;
            }
        }
        String lead = use.get(0);
        use.forEach(room -> session.change(now -> now.playing(room)));
        boolean stuck = Rooms.ours(state, lead, mine)
            && Rooms.group(state, lead).stream().anyMatch(member -> !Rooms.online(state, member));
        Reply reply = stuck ? playAsGrouped(use) : send(lead, () -> calls.ports().sonos()
            .playFavourite(lead, plan.favourite(), use.subList(1, use.size()), plan.levels().start()));
        if (reply.outcome() == Reply.Outcome.DONE || reply.outcome() == Reply.Outcome.UNSURE) {
            ownPlay |= reply.outcome() == Reply.Outcome.DONE;
            playedAt = calls.tick();
        }
    }

    /**
     * The group is ours but holds an offline room, which a regroup would have to move, and would fail at: so each
     * online room's volume is set and the favourite is played as things are.
     */
    private Reply playAsGrouped(List<String> use) {
        for (String room : use) {
            send(room, () -> calls.ports().sonos().setVolume(room, plan.levels().start()));
        }
        String lead = use.get(0);
        return send(lead, () -> calls.ports().sonos().playFavourite(lead, plan.favourite(), null, null));
    }

    private Reply send(String room, Supplier<CommandResult> call) {
        return calls.send(SessionState.music(room), calls.ports().sonos(), Rooms.path(room), call);
    }
}
