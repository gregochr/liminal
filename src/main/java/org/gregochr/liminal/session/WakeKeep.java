package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.RampRequest;
import org.gregochr.liminal.homecontrol.ServiceState;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/** Watches a wake's music once it plays, and fades it up, until it ends or is lost. */
final class WakeKeep {

    /** How long the music may be silent, or the rooms regrouped, before that is believed. */
    private static final Duration LOSS = Duration.ofSeconds(30);

    private static final Duration UNPOSTED = Duration.ofSeconds(60);

    /** How watching came to an end. */
    enum Result {
        /** Its time is up: the last volume is due. */
        END,
        /** The music stopped, and nobody is known to have stopped it. */
        LOST,
        /** A person or a client stopped it, or has the speakers now: it is left alone. */
        LEFT
    }

    private final Session session;
    private final Calls calls;
    private final WakePlan plan;
    private final Silence silence;
    private Fade fade;
    private String lead;
    private boolean faded;
    private Instant heard;
    private Instant silentSince;
    private Instant unnamedSince;
    private Instant regroupedSince;
    private Instant sounded;
    private boolean ready;

    WakeKeep(Session session, Calls calls) {
        this.session = session;
        this.calls = calls;
        this.plan = (WakePlan) session.plan();
        this.silence = new Silence(session, "the music");
        this.faded = !plan.levels().rises();
        this.heard = calls.tick();
        this.sounded = session.musicStartedAt();
    }

    Result until(Instant started, Instant end) {
        Instant fadeEnd = started.plus(Duration.ofMinutes(plan.levels().rampMinutes()));
        while (true) {
            List<String> mine = session.roomsHeld();
            if (mine.isEmpty() || !session.state().mayAct(SessionState.music(mine.get(0)))) {
                return Result.LEFT;
            }
            Result result = look(mine);
            if (result == null && stepping(fadeEnd)) {
                result = step(mine, started, fadeEnd);
            }
            if (result != null) {
                return result;
            }
            silence.heardAfter(calls.since(heard));
            if (!calls.now().isBefore(end) && over(end)) {
                return Result.END;
            }
            if (!calls.rest(Fade.TICK)) {
                return Result.LEFT;
            }
        }
    }

    /** Past its time a fade is still followed to its end, but no longer posted. */
    private boolean stepping(Instant fadeEnd) {
        return !faded && lead != null && (calls.now().isBefore(fadeEnd) || fade != null && fade.installed());
    }

    private boolean over(Instant end) {
        return faded || fade == null || fade.unseen() || silence.over(end, calls.since(heard));
    }

    /** Reads the rooms: what they are doing, and whether they are still ours. */
    private Result look(List<String> mine) {
        Optional<ServiceState> fresh = Calls.readable(calls.ports().sonos(), mine.stream().map(Rooms::path).toList());
        ready = false;
        if (fresh.isEmpty()) {
            return null;
        }
        heard = calls.tick();
        ServiceState state = fresh.get();
        List<String> online = Rooms.onlineOf(state, mine);
        follow(fresh, online, mine);
        Set<Rooms.Doing> doing = online.stream().map(room -> Rooms.doing(state, room, plan.favourite()))
            .collect(Collectors.toSet());
        boolean regrouped = !online.isEmpty() && !Rooms.ours(state, lead, mine);
        regroupedSince = since(regroupedSince, regrouped);
        if (lasted(regroupedSince)) {
            session.alert("Wake-up left alone", "The wake-up rooms were regrouped, and have been left alone.");
            return Result.LEFT;
        }
        boolean sounding = doing.contains(Rooms.Doing.OURS);
        // Other music was chosen by somebody: only silence is a loss.
        unnamedSince = since(unnamedSince, !sounding && doing.contains(Rooms.Doing.UNNAMED));
        if (doing.contains(Rooms.Doing.OTHER) || lasted(unnamedSince)) {
            return Result.LEFT;
        }
        ready = sounding && !regrouped;
        if (sounding) {
            sounded = calls.now();
        }
        silentSince = since(silentSince, !sounding && !doing.contains(Rooms.Doing.UNNAMED));
        return lasted(silentSince) ? silenced(state, mine) : null;
    }

    /** A silence another client asked for is a person's; one nobody asked for is a loss. */
    private Result silenced(ServiceState state, List<String> mine) {
        return Persons.since(calls.ports().sonos(), state, mine, sounded) ? Result.LEFT : Result.LOST;
    }

    /** Keeps the fade on a room that is online. */
    private void follow(Optional<ServiceState> fresh, List<String> online, List<String> mine) {
        if (!online.isEmpty() && !online.contains(lead)) {
            String running = Rooms.lead(fresh, mine, session.id().musicKey());
            lead = online.contains(running) ? running : online.get(0);
            fade = null;
        }
    }

    private Instant since(Instant first, boolean still) {
        return still ? Optional.ofNullable(first).orElse(calls.tick()) : null;
    }

    private boolean lasted(Instant first) {
        return first != null && calls.since(first).compareTo(LOSS) >= 0;
    }

    private Result step(List<String> mine, Instant started, Instant fadeEnd) {
        if (fade == null) {
            fade = fade(lead, started);
        }
        Fade.Status status = fade.tick(() -> ready && calls.now().isBefore(fadeEnd));
        fade.tellIfUnposted(UNPOSTED, "liminal could not fade up the wake-up music.");
        if (status == Fade.Status.RUNNING) {
            show();
        }
        faded = status == Fade.Status.SUCCEEDED || status == Fade.Status.BROKEN;
        if (status == Fade.Status.PAUSED) {
            if (fade.pausedBy() != null) {
                return Result.LEFT;
            }
            Optional<ServiceState> state = calls.ports().sonos().state();
            return state.map(now -> silenced(now, mine)).orElse(Result.LOST);
        }
        // Somebody has set the volume: what they set stays.
        return status == Fade.Status.TAKEN ? Result.LEFT : null;
    }

    private void show() {
        if (fade.member() != null) {
            Integer volume = session.note(SessionState.music(lead)).level();
            session.show(view -> new SessionView(view.id(), view.userId(), volume, fade.member().startAt(),
                fade.member().endAt(), fade.member().failures()));
        }
    }

    private Fade fade(String room, Instant started) {
        WakePlan.Levels levels = plan.levels();
        RampRequest request = new RampRequest(session.id().musicKey(), "wake", BigDecimal.valueOf(levels.start()),
            BigDecimal.valueOf(levels.target()), null, null,
            Duration.ofMinutes(Math.max(1, levels.rampMinutes())).toMillis(), null, false);
        Fade.Target target = new Fade.Target("the music", SessionState.music(room), calls.ports().sonos(),
            () -> session.context().followed(ServiceKind.SONOS), Rooms.path(room),
            ramp -> calls.ports().sonos().startRamp(room, ramp), false,
            seen -> Kept.rooms(session, session.roomsHeld(), seen));
        return new Fade(session, calls, target, request, started);
    }
}
