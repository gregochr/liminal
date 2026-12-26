package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.RampRequest;
import org.gregochr.liminal.homecontrol.Reported;
import org.gregochr.liminal.homecontrol.ResourceState;
import org.gregochr.liminal.homecontrol.ServiceState;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

/** A sleep's music: it is playing in the chosen rooms, or is started there, and then faded to a pause. */
final class SleepMusic {

    private static final Duration TO_PLAY = Duration.ofSeconds(20);

    private static final Duration TO_TRANSITION = Duration.ofSeconds(60);

    private static final Duration POLL = Duration.ofSeconds(2);

    private static final Duration UNPOSTED = Duration.ofSeconds(60);

    private static final Duration STATE_LAG = Duration.ofSeconds(2);

    private final Session session;
    private final Calls calls;
    private final SleepPlan plan;
    private final List<String> mine;
    /** Whether liminal has restarted since the sleep began, when a play it sent before may still be on its way. */
    private final boolean resumed;
    private boolean regrouped;

    SleepMusic(Session session, Calls calls, boolean resumed) {
        this.resumed = resumed;
        this.session = session;
        this.calls = calls;
        this.plan = (SleepPlan) session.plan();
        this.mine = session.roomsHeld();
    }

    void run() {
        Instant end = session.saved(record -> record.getEndsAt());
        if (session.musicStartedAt() == null && calls.now().isBefore(end) && !start()) {
            return;
        }
        follow(end);
    }

    private boolean unchanged() {
        return !mine.isEmpty() && mine.equals(session.roomsHeld())
            && session.state().mayAct(SessionState.music(mine.get(0)));
    }

    private boolean start() {
        Optional<ServiceState> fresh = Calls.readable(calls.ports().sonos(), mine.stream().map(Rooms::path).toList());
        if (!unchanged()) {
            return false;
        }
        List<String> use = fresh.map(state -> Rooms.onlineOf(state, mine)).orElse(mine);
        if (use.isEmpty()) {
            return failed("no room is online");
        }
        use.forEach(room -> session.change(now -> now.playing(room)));
        // Just after an older session's pause the state may still show it playing.
        boolean already = fresh.filter(state -> playingThere(state, use)).isPresent() && !justPaused();
        if (already) {
            // What is playing is what this sleep fades and pauses.
            String playing = Rooms.reported(fresh.orElseThrow(), use.get(0)).map(Reported::favourite).orElse(null);
            // With no favourites listed to name it by, a missing name says nothing: the plan's is what is expected.
            if (playing != null || Rooms.tellsNames(calls.ports().sonos())) {
                session.remember(record -> record.setFavourite(playing));
            }
        } else if (!play(fresh.orElse(null), use)) {
            return false;
        }
        Instant now = calls.now();
        session.remember(record -> record.setMusicStartedAt(now));
        return true;
    }

    private boolean justPaused() {
        return session.predecessors().stream().map(Session::pausedAt).anyMatch(
            paused -> paused != null && Duration.between(paused, calls.now()).compareTo(STATE_LAG) < 0);
    }

    private boolean playingThere(ServiceState state, List<String> use) {
        String lead = use.get(0);
        return Rooms.playing(state, lead) && Rooms.sounding(state, lead) && Rooms.ours(state, lead, mine)
            && Rooms.group(state, lead).containsAll(use);
    }

    /** Starts the favourite, once: a person is there to try again. */
    private boolean play(ServiceState state, List<String> use) {
        String lead = use.get(0);
        // A room that has dropped out of our group would be told to leave, which fails: then nothing is regrouped.
        boolean stuck = state != null && Rooms.ours(state, lead, mine)
            && Rooms.online(state, Rooms.coordinator(state, lead))
            && Rooms.group(state, lead).stream().anyMatch(member -> !Rooms.online(state, member));
        List<String> members = stuck ? null : use.subList(1, use.size());
        session.save();
        Reply reply = calls.send(use.stream().map(SessionState::music).collect(Collectors.toSet()),
            SessionState.music(lead), calls.ports().sonos(), Rooms.path(lead),
            () -> calls.ports().sonos().playFavourite(lead, plan.favourite(), members, null));
        if (reply.outcome() == Reply.Outcome.ENDED) {
            return false;
        }
        if (reply.outcome() != Reply.Outcome.FAILED) {
            return awaitPlaying(use, Duration.ZERO);
        }
        // Stale: queued behind something, which after a restart may be the play this sleep sent before it. Only the
        // state can say whose music comes of it.
        return resumed && "stale".equals(reply.reason())
            ? awaitPlaying(use, Calls.SETTLE_LIMIT) : failed(reply.reason());
    }

    /** Waits for the favourite to show; while a command is pending, for as long as given, it has had no time yet. */
    private boolean awaitPlaying(List<String> use, Duration queued) {
        Instant first = calls.tick();
        Instant since = first;
        while (unchanged()) {
            Optional<ServiceState> fresh = calls.ports().sonos().state();
            if (fresh.filter(state -> playingThere(state, use)
                    && Rooms.doing(state, use.get(0), plan.favourite()) == Rooms.Doing.OURS).isPresent()) {
                return true;
            }
            if (calls.since(first).compareTo(queued) < 0 && pending(fresh, use.get(0))) {
                since = calls.tick();
            }
            boolean coming = fresh.filter(state -> Rooms.transitioning(state, use.get(0))
                && Rooms.doing(state, use.get(0), plan.favourite()) == Rooms.Doing.OURS).isPresent();
            if (calls.since(since).compareTo(coming ? TO_TRANSITION : TO_PLAY) >= 0) {
                return failed("it did not start playing");
            }
            if (!calls.rest(POLL)) {
                return false;
            }
        }
        return false;
    }

    private static boolean pending(Optional<ServiceState> fresh, String room) {
        return fresh.flatMap(state -> state.resource(Rooms.path(room)))
            .map(ResourceState::pendingCommandId).isPresent();
    }

    private boolean failed(String reason) {
        if (unchanged()) {
            SessionView view = session.view();
            session.tell(screens -> screens.failed(view, reason));
        }
        return false;
    }

    private void follow(Instant end) {
        String lead = Rooms.lead(calls.ports().sonos().state(), mine, session.id().musicKey());
        Fade fade = fade(lead);
        Silence silence = new Silence(session, "the music");
        while (unchanged()) {
            Fade.Status status = fade.tick(() -> calls.now().isBefore(end) && chosen(lead));
            if (status.settled()) {
                return;
            }
            if (status == Fade.Status.RUNNING) {
                show(lead, fade);
            } else if (status == Fade.Status.PENDING && regrouped) {
                // A newer session regroups the rooms it takes: that is not somebody else's doing.
                if (unchanged()) {
                    session.alert("Fade ended early",
                        "The fade of the music was left alone, because the rooms have been regrouped.");
                }
                return;
            }
            fade.tellIfUnposted(UNPOSTED, "liminal could not start fading your music down.");
            silence.heardAfter(fade.unheard());
            if (!calls.now().isBefore(end) && (fade.unseen() || silence.over(end, fade.unheard()))) {
                new EndActions(session, calls).pause(mine);
                return;
            }
            if (!calls.rest(Fade.EVERY)) {
                return;
            }
        }
    }

    /** Whether a fade may be posted: the rooms are still ours, and nothing else plays in them. */
    private boolean chosen(String lead) {
        Optional<ServiceState> fresh = calls.ports().sonos().state().filter(state -> Rooms.online(state, lead));
        if (fresh.isEmpty()) {
            return false;
        }
        ServiceState state = fresh.get();
        regrouped = !Rooms.ours(state, lead, mine);
        Rooms.Doing doing = Rooms.doing(state, lead, session.favourite());
        return !regrouped && (doing == Rooms.Doing.OURS || doing == Rooms.Doing.SILENT || unnamedAtFirst(lead, doing));
    }

    /**
     * Before the sleep's first fade, sound that cannot be named, with no favourites listed, is what was just put on:
     * after a fade it may be what somebody has chosen since.
     */
    private boolean unnamedAtFirst(String lead, Rooms.Doing doing) {
        return doing == Rooms.Doing.UNNAMED && session.note(SessionState.music(lead)).ramp() == null
            && !Rooms.tellsNames(calls.ports().sonos());
    }

    private void show(String lead, Fade fade) {
        if (fade.member() == null) {
            return;
        }
        Integer volume = session.note(SessionState.music(lead)).level();
        session.show(view -> new SessionView(view.id(), view.userId(), volume == null ? view.volume() : volume,
            fade.member().startAt(), fade.member().endAt(), fade.member().failures()));
    }

    private Fade fade(String lead) {
        Instant started = session.saved(record -> record.getStartedAt());
        RampRequest request = new RampRequest(session.id().musicKey(), plan.curve(), null, BigDecimal.ZERO, null,
            null, Duration.ofMinutes(plan.minutes()).toMillis(), null, true);
        Fade.Target target = new Fade.Target("the music", SessionState.music(lead), calls.ports().sonos(),
            () -> session.context().followed(ServiceKind.SONOS), Rooms.path(lead),
            ramp -> calls.ports().sonos().startRamp(lead, ramp), false,
            seen -> Kept.rooms(session, mine, seen));
        return new Fade(session, calls, target, request, started);
    }
}
