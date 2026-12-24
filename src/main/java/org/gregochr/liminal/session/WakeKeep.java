package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.RampRequest;
import org.gregochr.liminal.homecontrol.ServiceState;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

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
    private final Map<String, Integer> seen;
    private final Silence silence;
    private Fade fade;
    private String lead;
    private boolean faded;
    private boolean again;
    private Instant heard;
    private Instant silentSince;
    private Instant regroupedSince;
    private boolean ready;

    WakeKeep(Session session, Calls calls, Map<String, Integer> seen) {
        this.session = session;
        this.calls = calls;
        this.plan = (WakePlan) session.plan();
        this.seen = seen;
        this.silence = new Silence(session, "the music");
        this.faded = !plan.levels().rises();
        this.heard = calls.tick();
    }

    Result until(Instant started, Instant end) {
        Instant fadeEnd = started.plus(Duration.ofMinutes(plan.levels().rampMinutes()));
        while (true) {
            List<String> mine = session.roomsHeld();
            if (mine.isEmpty() || !session.state().mayAct(SessionState.music(mine.get(0)))) {
                return Result.LEFT;
            }
            Result result = look(mine);
            // Past its time it is still followed to its end, but no longer posted.
            if (result == null && !faded && lead != null
                    && (calls.now().isBefore(fadeEnd) || fade != null && fade.installed())) {
                result = step(mine, started, fadeEnd);
            }
            if (result != null) {
                return result;
            }
            silence.heardAfter(calls.since(heard));
            if (!calls.now().isBefore(end) && (faded || fade == null || !fade.installed()
                    || fade.member() == null || silence.over(end, calls.since(heard)))) {
                return Result.END;
            }
            if (!calls.rest(Fade.TICK)) {
                return Result.LEFT;
            }
        }
    }

    /** Reads the rooms: whether the music still sounds, and whether they are still ours. */
    private Result look(List<String> mine) {
        Optional<ServiceState> fresh = Calls.readable(calls.ports().sonos(), mine.stream().map(Rooms::path).toList());
        ready = false;
        if (fresh.isEmpty()) {
            return null;
        }
        heard = calls.tick();
        ServiceState state = fresh.get();
        List<String> online = Rooms.onlineOf(state, mine);
        boolean sounding = online.stream().anyMatch(room -> Rooms.sounding(state, room)
            && Rooms.favourite(state, room, plan.favourite()));
        if (!online.isEmpty() && !online.contains(lead)) {
            lead = Rooms.lead(fresh, mine, session.id().musicKey());
            lead = online.contains(lead) ? lead : online.get(0);
            fade = null;
        }
        boolean regrouped = !online.isEmpty() && !Rooms.ours(state, lead, mine);
        ready = sounding && !regrouped;
        silentSince = sounding ? null : Optional.ofNullable(silentSince).orElse(calls.tick());
        regroupedSince = regrouped ? Optional.ofNullable(regroupedSince).orElse(calls.tick()) : null;
        if (regroupedSince != null && calls.since(regroupedSince).compareTo(LOSS) >= 0) {
            session.alert("Wake-up left alone", "The wake-up rooms were regrouped, and have been left alone.");
            return Result.LEFT;
        }
        return silentSince != null && calls.since(silentSince).compareTo(LOSS) >= 0 ? Result.LOST : null;
    }

    private Result step(List<String> mine, Instant started, Instant fadeEnd) {
        if (fade == null) {
            fade = fade(lead, started);
        }
        Fade.Status status = fade.tick(() -> ready && calls.now().isBefore(fadeEnd));
        fade.tellIfUnposted(UNPOSTED, "liminal could not fade up the wake-up music.");
        if (status == Fade.Status.RUNNING) {
            saw(mine);
        } else if (status == Fade.Status.PAUSED) {
            return fade.pausedBy() == null ? Result.LOST : Result.LEFT;
        } else if (status == Fade.Status.SUCCEEDED) {
            saw(mine);
            faded = true;
        } else if (status == Fade.Status.TAKEN) {
            // Somebody has set the volume: what they set stays.
            return Result.LEFT;
        } else if (status == Fade.Status.BROKEN) {
            faded = again;
            again = true;
            fade.again();
        }
        return null;
    }

    private void saw(List<String> mine) {
        Optional<ServiceState> state = calls.ports().sonos().state();
        for (String room : mine) {
            state.map(now -> Rooms.volume(now, room)).ifPresent(volume -> seen.put(room, volume));
        }
        if (fade.member() != null) {
            session.show(view -> new SessionView(view.id(), view.userId(), seen.get(lead),
                fade.member().startAt(), fade.member().endAt(), fade.member().failures()));
        }
    }

    private Fade fade(String room, Instant started) {
        WakePlan.Levels levels = plan.levels();
        RampRequest request = new RampRequest(session.id().musicKey(), "wake", BigDecimal.valueOf(levels.start()),
            BigDecimal.valueOf(levels.target()), null, null,
            Duration.ofMinutes(Math.max(1, levels.rampMinutes())).toMillis(), null, false);
        Fade.Target target = new Fade.Target("the music", SessionState.music(room), calls.ports().sonos(),
            () -> session.context().followed(ServiceKind.SONOS), Rooms.path(room),
            ramp -> calls.ports().sonos().startRamp(room, ramp), false);
        return new Fade(session, calls, target, request, started);
    }
}
