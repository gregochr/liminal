package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.HueGroup;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

/** One person's stop of some sessions, which learns what it came to. */
final class StopRequest {

    private final CompletableFuture<StopOutcome> outcome = new CompletableFuture<>();
    /** Rooms still to answer, and one more until every session the press stops has had its rooms counted. */
    private final AtomicInteger waiting = new AtomicInteger(1);
    private volatile StopOutcome dropped = StopOutcome.QUIET;

    /**
     * Quietens what a session holds: every room it sent a play to, and its lights while it has work to do.
     *
     * @param session whose
     * @param mode how it is asked
     * @param lights whether its lights too
     * @param done what a stop saved before a restart has already landed, which is left alone
     */
    void send(Session session, Stopping.Mode mode, boolean lights, Set<String> done) {
        SessionState state = session.state();
        List<String> rooms = new ArrayList<>(state.rooms());
        if (!state.played().isEmpty()) {
            rooms.retainAll(state.played());
        }
        Stops.Reason why = new Stops.Reason(mode, null);
        Map<String, Stops.Reason> targets = new LinkedHashMap<>();
        rooms.stream().map(SessionState::music).filter(name -> !done.contains(name))
            .forEach(name -> targets.put(name, why));
        int music = targets.size();
        if (lights) {
            session.plan().hueGroups().stream().map(HueGroup::path).filter(state.lights()::contains)
                .map(SessionState::light).filter(name -> !done.contains(name))
                .forEach(name -> targets.put(name, why));
        }
        // Counted before the first thread starts: none can answer for the others.
        waiting.addAndGet(music);
        Set<String> fresh = session.stop(targets);
        Stopping stopping = new Stopping(session);
        targets.keySet().forEach(name -> {
            if (!name.startsWith("sonos:")) {
                outcome.complete(StopOutcome.STOPPING);
                if (fresh.contains(name)) {
                    stopping.work(name, ignored -> { });
                }
            } else if (fresh.contains(name)) {
                stopping.work(name, once());
            } else {
                once().accept(StopOutcome.STOPPING);
            }
        });
    }

    private java.util.function.Consumer<StopOutcome> once() {
        AtomicInteger heard = new AtomicInteger();
        return result -> {
            if (result == StopOutcome.STOPPING) {
                outcome.complete(result);
            }
            if (heard.getAndIncrement() == 0) {
                if (result != StopOutcome.STOPPING && result != StopOutcome.QUIET) {
                    dropped = result;
                }
                answered();
            }
        };
    }

    /** What the stop came to, known once every room has been dealt with, or one of them has been sent a call. */
    CompletableFuture<StopOutcome> outcome(boolean found) {
        if (!found) {
            outcome.complete(StopOutcome.NO_SESSION);
        } else {
            answered();
        }
        return outcome;
    }

    private void answered() {
        if (waiting.decrementAndGet() == 0) {
            outcome.complete(dropped);
        }
    }
}
