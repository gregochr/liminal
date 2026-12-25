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

    /** How often the time the music last sounded is kept. */
    private static final Duration KEPT_EVERY = Duration.ofSeconds(10);

    /** The speaker's event, which the state waits for, comes after the command's end: asked from this much before. */
    static final Duration EVENT_LAG = Duration.ofSeconds(10);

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
    private Instant strangeSince;
    private Instant regroupedSince;
    private Instant sounded;
    private Instant settled = Instant.MAX;
    private boolean ready;

    WakeKeep(Session session, Calls calls) {
        this.session = session;
        this.calls = calls;
        this.plan = (WakePlan) session.plan();
        this.silence = new Silence(session, "the music");
        this.faded = !plan.levels().rises();
        this.heard = calls.tick();
        Instant last = session.saved(record -> record.getSoundedAt());
        this.sounded = last == null ? session.musicStartedAt() : last;
    }

    Result until(Instant started, Instant end) {
        Instant fadeEnd = started.plus(Duration.ofMinutes(plan.levels().rampMinutes()));
        settled = settledFrom(started, fadeEnd);
        while (true) {
            // The rooms and the permission to act on them are read at once.
            SessionState now = session.state();
            List<String> mine = now.rooms();
            if (mine.isEmpty() || !now.mayAct(SessionState.music(mine.get(0)))) {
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
            if (!calls.rest(Fade.EVERY)) {
                return Result.LEFT;
            }
        }
    }

    /** Once the fade is over, and the state has caught up with its last step, a lower volume is somebody's. */
    private Instant settledFrom(Instant started, Instant fadeEnd) {
        return (plan.levels().rises() ? fadeEnd : started).plus(EVENT_LAG);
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
            session.alertMusic("Wake-up left alone", "The wake-up rooms were regrouped, and have been left alone.");
            return Result.LEFT;
        }
        return listen(state, mine, online, doing, regrouped);
    }

    /** What the rooms that answer are sounding, and for how long that has been so. */
    private Result listen(ServiceState state, List<String> mine, List<String> online, Set<Rooms.Doing> doing,
            boolean regrouped) {
        boolean sounding = doing.contains(Rooms.Doing.OURS);
        // Sound with no name says nothing while the service lists no favourites to name it by.
        boolean unnamed = !sounding && doing.contains(Rooms.Doing.UNNAMED);
        boolean other = !sounding && doing.contains(Rooms.Doing.OTHER);
        strangeSince = since(strangeSince, other || unnamed && Rooms.tellsNames(calls.ports().sonos()));
        if (lasted(strangeSince)) {
            if (!other) {
                session.alertMusic("Wake-up left alone", "Something else is playing, and has been left alone.");
            }
            return Result.LEFT;
        }
        ready = sounding && !regrouped;
        if (sounding) {
            hear(state, online);
        }
        silentSince = since(silentSince, !sounding && !other && !unnamed);
        return lasted(silentSince) ? silenced(state, mine) : null;
    }

    /** Keeps when the music sounded, and after the fade at what volume each room had it. */
    private void hear(ServiceState state, List<String> online) {
        sounded = calls.now();
        Instant last = session.saved(record -> record.getSoundedAt());
        if (last == null || Duration.between(last, sounded).compareTo(KEPT_EVERY) >= 0) {
            Instant now = sounded;
            session.remember(record -> record.setSoundedAt(now));
        }
        // While the fade is still rising, a level is just how far it has got.
        if (!sounded.isBefore(settled)) {
            online.stream().filter(room -> Rooms.doing(state, room, plan.favourite()) == Rooms.Doing.OURS).forEach(
                room -> session.note(SessionState.music(room), note -> note.heard(Rooms.volume(state, room))));
        }
    }

    private Result silenced(ServiceState state, List<String> mine) {
        return Persons.since(calls.ports().sonos(), state, mine, sounded.minus(EVENT_LAG)) ? Result.LEFT : Result.LOST;
    }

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
            // Nobody is named: not yet a loss. What sounds now decides, and the fade is looked for again.
            fade = null;
            return null;
        }
        if (status == Fade.Status.TAKEN) {
            if (session.state().owns(SessionState.music(lead))) {
                // Somebody has set the volume: what they set stays.
                return Result.LEFT;
            }
            // A newer session has the first room: the wake goes on in those that are left.
            fade = null;
            lead = null;
        }
        return null;
    }

    private void show() {
        if (fade.member() != null) {
            Integer volume = session.note(SessionState.music(lead)).level();
            session.show(view -> new SessionView(view.id(), view.userId(), volume, fade.member().startAt(),
                fade.member().endAt(), fade.member().failures()));
        }
    }

    private Fade fade(String room, Instant started) {
        // The fade goes with the wake to another room, with any nudges a person has given it.
        session.musicFade().ifPresent(
            latest -> session.note(SessionState.music(room), note -> note.carrying(latest.ramp())));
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
