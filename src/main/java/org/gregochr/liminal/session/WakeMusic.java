package org.gregochr.liminal.session;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

/**
 * A wake's music, looked after until its end: it is got going, kept going and faded up, and started again once if it
 * stops with nobody known to have stopped it.
 */
final class WakeMusic {

    /** How long after the music started it is looked after at least. */
    static final Duration AT_LEAST = Duration.ofMinutes(10);

    private final Session session;
    private final Calls calls;
    private final WakePlan plan;
    private final WakeGoal goal;
    private final Map<String, Integer> seen = new HashMap<>();

    WakeMusic(Session session, Calls calls) {
        this.session = session;
        this.calls = calls;
        this.plan = (WakePlan) session.plan();
        this.goal = new WakeGoal(calls.ports().sonos(), plan, session.id().musicKey());
    }

    void run() {
        Instant started = session.musicStartedAt();
        if (started == null) {
            if (!new WakeSeek(session, calls, goal).until(session.saved(record -> record.getDeadline()))) {
                return;
            }
            started = started();
        }
        keep(started);
    }

    private Instant started() {
        Instant now = calls.now();
        Instant fade = now.plus(Duration.ofMinutes(plan.levels().rampMinutes()));
        Instant least = now.plus(AT_LEAST);
        session.remember(record -> {
            record.setMusicStartedAt(now);
            record.setEndsAt(fade.isAfter(least) ? fade : least);
        });
        return now;
    }

    private void keep(Instant started) {
        Instant end = session.saved(record -> record.getEndsAt());
        int losses = 0;
        while (true) {
            WakeKeep.Result result = new WakeKeep(session, calls, seen).until(started, end);
            if (result == WakeKeep.Result.END) {
                new EndActions(session, calls, seen).volume(session.roomsHeld(), plan.levels().target());
                return;
            }
            if (result != WakeKeep.Result.LOST) {
                return;
            }
            losses++;
            if (losses > 1) {
                session.alert("Wake-up music stopped", "The wake-up music stopped again, and was left stopped.");
                return;
            }
            session.alert("Wake-up music restarted", "The wake-up music stopped, and is being started again.");
            seen.clear();
            if (!new WakeSeek(session, calls, goal).until(calls.now().plus(AT_LEAST))) {
                return;
            }
            Instant least = calls.now().plus(AT_LEAST);
            end = end.isAfter(least) ? end : least;
        }
    }
}
