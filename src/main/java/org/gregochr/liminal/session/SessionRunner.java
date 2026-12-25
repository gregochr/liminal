package org.gregochr.liminal.session;

import java.util.stream.Collectors;
import java.util.Set;
import org.gregochr.liminal.homecontrol.Contained;
import org.gregochr.liminal.homecontrol.HueGroup;
import org.gregochr.liminal.homecontrol.StopSignal;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Executors;

/** Runs a session's parts, each on its own thread, so that the lights and the music never wait for one another. */
final class SessionRunner {

    private static final Logger LOG = LoggerFactory.getLogger(SessionRunner.class);

    private static final Duration TRYING = Duration.ofSeconds(60);

    private static final Duration SAVE_WAIT = Duration.ofSeconds(10);

    private static final String FAILED = "liminal failed while running your session.";

    /**
     * Starts everything the session still has. Every part is enlisted before the first one runs, so that a quick one
     * cannot make the session look ended while another has yet to begin.
     *
     * @param isNew whether it has still to be saved
     */
    void start(Session session, boolean isNew) {
        Calls calls = new Calls(session);
        Map<String, Runnable> parts = new LinkedHashMap<>();
        for (HueGroup group : session.plan().hueGroups()) {
            if (session.state().lights().contains(group.path())) {
                parts.put(SessionState.light(group.path()), () -> new Lights(session, calls, group).run());
            }
        }
        if (!session.state().rooms().isEmpty()) {
            parts.put("music", session.plan() instanceof SleepPlan
                ? () -> new SleepMusic(session, calls, !isNew).run() : () -> new WakeMusic(session, calls).run());
        }
        // A part that was over is not started again.
        parts.keySet().removeIf(session::settled);
        if (parts.isEmpty()) {
            parts.put("nothing", () -> { });
        }
        session.change(now -> now.enlist(parts.size()));
        StopSignal saved = isNew ? save(session, calls) : null;
        parts.forEach((name, body) -> {
            Set<String> targets = targets(session, name);
            spawn(session, name, () -> {
                if (saved == null || awaitSaved(session, calls, saved)) {
                    calls.handOver(targets);
                    body.run();
                }
            });
        });
    }

    private static Set<String> targets(Session session, String part) {
        return "music".equals(part)
            ? session.roomsHeld().stream().map(SessionState::music).collect(Collectors.toSet()) : Set.of(part);
    }

    /**
     * Saves it before its first call. A wake starts without its save if that fails; a sleep waits for it, until the
     * deadline, with the pushes of missing music.
     */
    private StopSignal save(Session session, Calls calls) {
        Instant deadline = session.saved(record -> record.getDeadline());
        StopSignal done = session.saveNew(deadline, session.id().kind() == SessionKind.SLEEP);
        if (session.id().kind() == SessionKind.SLEEP) {
            // With no thread for this the sleep is saved all the same: only the telling is lost.
            Spawner.tryStart(session.ports().spawner(), session.id().musicKey() + " save watch", () -> {
                if (calls.await(done, TRYING) && !done.stopped() && !session.quiet().stopped()) {
                    session.alert("Sleep timer still trying", "liminal cannot save your sleep timer yet.");
                }
            });
        }
        return done;
    }

    private boolean awaitSaved(Session session, Calls calls, StopSignal saved) {
        if (session.id().kind() == SessionKind.WAKE) {
            // A database that hangs, rather than fails, holds a wake no longer than this.
            return calls.await(saved, SAVE_WAIT) && !session.halt().stopped();
        }
        // Its own clock on the deadline: a database that hangs never answers the saving thread.
        Instant deadline = session.saved(record -> record.getDeadline());
        while (!saved.stopped() && !session.halt().stopped() && calls.now().isBefore(deadline)) {
            Duration left = Duration.between(calls.now(), deadline);
            if (!calls.await(saved, left.compareTo(TRYING) < 0 ? left : TRYING)) {
                return false;
            }
        }
        if (session.halt().stopped()) {
            return false;
        }
        if (session.id().kind() == SessionKind.SLEEP && !session.stored()) {
            session.alertOnce("Sleep timer failed", "liminal could not save your sleep timer, and did not start it.");
            return false;
        }
        return true;
    }

    /** A part with no thread has failed: the user hears of it, and it does not hold the session open. */
    private void spawn(Session session, String name, Runnable body) {
        if (!Spawner.tryStart(session.ports().spawner(), session.id().musicKey() + " " + name,
                () -> run(session, name, body))) {
            session.alertOnce("Something went wrong", FAILED);
            session.partEnded();
        }
    }

    private void run(Session session, String name, Runnable body) {
        Object finished = Contained.call(Executors.callable(body, Boolean.TRUE), LOG, "A session's part failed");
        if (finished == null) {
            session.alertOnce("Something went wrong", FAILED);
        } else if (!session.abandoned()) {
            session.settle(name);
        }
        // A call of this part's may have landed after the stop's own: so the stop is sent again.
        if (session.state().stopped() && !session.quiet().stopped()) {
            stopAgain(session, name);
        }
        session.partEnded();
    }
    private void stopAgain(Session session, String name) {
        if (name.startsWith("hue:")) {
            new Stopping(session).light(HueGroup.parse(name.substring("hue:".length())));
        } else {
            new StopRequest().send(session, Stopping.Mode.LIVE, false, Set.of());
        }
    }
}
