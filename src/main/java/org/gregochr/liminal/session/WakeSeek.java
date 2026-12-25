package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.CommandResult;
import org.gregochr.liminal.homecontrol.ServiceState;
import org.gregochr.liminal.homecontrol.StopSignal;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;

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

    private static final Duration CHOSEN = Duration.ofSeconds(30);

    private final Session session;
    private final Calls calls;
    private final WakePlan plan;
    private final WakeGoal goal;
    /** When the music was lost, or null when it has yet to sound: then nothing else playing holds it up. */
    private final Instant since;
    private Instant strangeSince;
    private boolean toldMissing;
    private boolean ownPlay;
    private Instant playedAt;
    private Instant transitioningSince;

    /**
     * Makes a search for a wake's music.
     *
     * @param since from when a command of somebody else's is theirs, or null if the music has not yet played
     */
    WakeSeek(Session session, Calls calls, WakeGoal goal, Instant since) {
        this.since = since;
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
        // With no thread for this the music is sought all the same: only the telling is lost.
        Spawner.tryStart(session.ports().spawner(), session.id().musicKey() + " watch", () -> {
            if (calls.await(over, TRYING) && !over.stopped() && !session.quiet().stopped()) {
                session.alertMusic("Wake-up still trying", "There is no wake-up music yet. liminal is still trying.");
            }
        });
    }

    private boolean seek(Instant deadline) {
        while (going()) {
            List<String> mine = session.roomsHeld();
            Optional<ServiceState> fresh = Calls.readable(calls.ports().sonos(),
                mine.stream().map(Rooms::path).toList());
            if (fresh.isPresent() && chosenSinceLost(fresh.get(), mine)) {
                return false;
            }
            // Nothing is played over sound: it is waited for, to turn out to be ours.
            if (strangeSince == null && fresh.isPresent() && round(fresh.get(), mine, deadline)) {
                return going();
            }
            if (!calls.now().isBefore(deadline) && !waiting()) {
                String reason = "liminal could not play your wake-up music.";
                if (session.alertMusic("Wake-up failed", reason)) {
                    SessionView view = session.view();
                    session.tell(screens -> screens.failed(view, reason));
                }
                return false;
            }
            calls.rest(waiting() || strangeSince != null ? LOOK : ROUND);
        }
        return false;
    }

    private boolean chosenSinceLost(ServiceState state, List<String> mine) {
        if (since == null) {
            return false;
        }
        Set<Rooms.Doing> doing = mine.stream().map(room -> Rooms.doing(state, room, plan.favourite()))
            .collect(Collectors.toSet());
        boolean other = doing.contains(Rooms.Doing.OTHER);
        boolean strange = !doing.contains(Rooms.Doing.OURS)
            && (other || doing.contains(Rooms.Doing.UNNAMED) && Rooms.tellsNames(calls.ports().sonos()));
        strangeSince = strange ? Optional.ofNullable(strangeSince).orElse(calls.tick()) : null;
        if (strange && calls.since(strangeSince).compareTo(CHOSEN) >= 0) {
            if (!other) {
                session.alertMusic("Wake-up left alone", "Something else is playing, and has been left alone.");
            }
            return true;
        }
        return Persons.since(calls.ports().sonos(), state, mine, since);
    }

    private boolean going() {
        SessionState now = session.state();
        return !now.rooms().isEmpty() && now.mayAct(SessionState.music(now.rooms().get(0)));
    }

    private boolean waiting() {
        return playedAt != null && calls.since(playedAt).compareTo(TO_PLAY) < 0
            || transitioningSince != null && calls.since(transitioningSince).compareTo(TO_TRANSITION) < 0;
    }

    /**
     * One round: true when the goal is met, otherwise what can bring it nearer is sent. Nothing is sent once the
     * deadline has passed: a play already out is only waited for.
     */
    private boolean round(ServiceState state, List<String> mine, Instant deadline) {
        List<String> use = Rooms.onlineOf(state, mine);
        tellOfMissing(use);
        if (use.isEmpty()) {
            return false;
        }
        if (goal.met(state, use, mine, ownPlay, level())) {
            return true;
        }
        String lead = use.get(0);
        boolean coming = Rooms.transitioning(state, lead)
            && Rooms.doing(state, lead, plan.favourite()) == Rooms.Doing.OURS;
        transitioningSince = coming ? Optional.ofNullable(transitioningSince).orElse(calls.tick()) : null;
        if (!waiting() && calls.now().isBefore(deadline)) {
            unmuteThenPlay(state, use, mine);
        }
        return false;
    }

    private void tellOfMissing(List<String> use) {
        List<String> missing = plan.rooms().stream().filter(room -> !use.contains(room)).toList();
        if (!missing.isEmpty() && !toldMissing) {
            toldMissing = true;
            session.alertMusic("Wake-up rooms missing", "Not reachable for the wake-up: " + String.join(", ", missing));
        }
    }

    /**
     * The volume the music comes back at: where the saved fade has got to, as a person's nudge moved it, and once
     * its end has passed where it was going. A room turned down after that keeps its level, if it is below what it
     * could have reached: its own cap may hold it lower than the target with nobody's doing.
     */
    private int level() {
        Instant started = session.musicStartedAt();
        int planned = plan.levels().at(started == null ? Duration.ZERO : Duration.between(started, calls.now()));
        if (since == null) {
            return planned;
        }
        return session.musicFade().map(note -> note.reached(calls.now()))
            .or(() -> session.roomsHeld().stream().filter(room -> turnedDown(room, planned))
                .map(room -> session.note(SessionState.music(room)).heard()).findFirst())
            .orElse(planned);
    }

    private boolean turnedDown(String room, int planned) {
        Integer heard = session.note(SessionState.music(room)).heard();
        return heard != null && heard < Math.min(planned, goal.cap(room));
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
        // A play of our own ends a fade: its command says nothing about a person after this.
        use.forEach(room -> session.note(SessionState.music(room), Note::unposted));
        // Saved before the play, so that a restart knows every room that was sent one.
        session.save();
        Reply reply = stuck(state, lead, mine) ? playAsGrouped(use) : play(use);
        if (reply.outcome() == Reply.Outcome.DONE || reply.outcome() == Reply.Outcome.UNSURE) {
            ownPlay |= reply.outcome() == Reply.Outcome.DONE;
            playedAt = calls.tick();
        }
    }

    /**
     * Whether the group is ours, is led by a room that is there, and holds an offline room, which a regroup would
     * have to move and would fail at. A play that names its members does not need an offline coordinator.
     */
    private boolean stuck(ServiceState state, String lead, List<String> mine) {
        return Rooms.ours(state, lead, mine) && Rooms.online(state, Rooms.coordinator(state, lead))
            && Rooms.group(state, lead).stream().anyMatch(member -> !Rooms.online(state, member));
    }

    private Reply play(List<String> use) {
        return send(use, () -> calls.ports().sonos()
            .playFavourite(use.get(0), plan.favourite(), use.subList(1, use.size()), level()));
    }

    /** Each online room's volume is set and the favourite is played as things are. */
    private Reply playAsGrouped(List<String> use) {
        for (String room : use) {
            send(room, () -> calls.ports().sonos().setVolume(room, level()));
        }
        String lead = use.get(0);
        return send(use, () -> calls.ports().sonos().playFavourite(lead, plan.favourite(), null, null));
    }

    /** A play names every room in use, and is waited for by a session that takes any of them. */
    private Reply send(List<String> use, Supplier<CommandResult> call) {
        Set<String> names = use.stream().map(SessionState::music).collect(Collectors.toSet());
        return calls.send(names, SessionState.music(use.get(0)), calls.ports().sonos(), Rooms.path(use.get(0)),
            call);
    }

    private Reply send(String room, Supplier<CommandResult> call) {
        return calls.send(SessionState.music(room), calls.ports().sonos(), Rooms.path(room), call);
    }
}
