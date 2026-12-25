package org.gregochr.liminal.session;

import java.time.Duration;
import java.time.Instant;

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

    WakeMusic(Session session, Calls calls) {
        this.session = session;
        this.calls = calls;
        this.plan = (WakePlan) session.plan();
        this.goal = new WakeGoal(calls.ports().sonos(), plan, session.id().musicKey());
    }

    void run() {
        Instant started = session.musicStartedAt();
        if (started == null) {
            if (!new WakeSeek(session, calls, goal, null).until(session.saved(record -> record.getDeadline()))) {
                return;
            }
            started = started();
        } else if (session.saved(record -> record.getLostAt()) != null && !again()) {
            return;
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
        while (true) {
            WakeKeep.Result result = new WakeKeep(session, calls)
                .until(started, session.saved(record -> record.getEndsAt()));
            if (result == WakeKeep.Result.END) {
                if (plan.levels().rises()) {
                    new EndActions(session, calls).volume(session.roomsHeld(), plan.levels().target());
                }
                return;
            }
            if (result != WakeKeep.Result.LOST) {
                return;
            }
            int losses = session.saved(record -> record.getLosses()) + 1;
            session.remember(record -> {
                record.setLosses(losses);
                record.setLostAt(losses == 1 ? calls.now() : null);
            });
            if (losses > 1) {
                session.alertMusic("Wake-up music stopped", "The wake-up music stopped again, and was left stopped.");
                return;
            }
            session.alertMusic("Wake-up music restarted", "The wake-up music stopped, and is being started again.");
            if (!again()) {
                return;
            }
        }
    }

    /** Gets lost music back, and looks after it for as long again. */
    private boolean again() {
        // What was asked since the music last sounded is somebody's wish, also if liminal was away then.
        Instant sounded = session.saved(record -> record.getSoundedAt() == null
            ? record.getLostAt() : record.getSoundedAt());
        if (!new WakeSeek(session, calls, goal, sounded.minus(WakeKeep.EVENT_LAG))
                .until(calls.now().plus(AT_LEAST))) {
            return false;
        }
        Instant least = calls.now().plus(AT_LEAST);
        session.remember(record -> {
            record.setLostAt(null);
            record.setEndsAt(record.getEndsAt().isAfter(least) ? record.getEndsAt() : least);
        });
        return true;
    }
}
