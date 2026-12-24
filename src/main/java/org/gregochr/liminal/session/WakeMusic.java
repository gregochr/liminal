package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.CommandResult;
import org.gregochr.liminal.homecontrol.RampRequest;
import org.gregochr.liminal.homecontrol.ServiceState;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * A wake's music: a loop towards a goal read from a fresh state, then a gentle rise. One dead speaker never silences
 * the others, and a failure is tried again until the deadline.
 */
final class WakeMusic {

    private static final Duration ROUND = Duration.ofSeconds(15);

    private static final Duration LOOK = Duration.ofSeconds(2);

    private static final Duration TO_PLAY = Duration.ofSeconds(20);

    private static final Duration TRYING = Duration.ofSeconds(60);

    private final Session session;
    private final Calls calls;
    private final WakePlan plan;
    private final WakeGoal goal;
    private boolean toldMissing;

    WakeMusic(Session session, Calls calls, WakePlan plan) {
        this.session = session;
        this.calls = calls;
        this.plan = plan;
        this.goal = new WakeGoal(calls.ports().sonos(), plan);
    }

    void run(Instant deadline) {
        if (!reachGoal(deadline)) {
            if (!session.over()) {
                session.partStarted(false);
            }
        } else if (plan.levels().rises()) {
            fade().run(calls.now().plus(RampRunner.PATIENCE), session::partStarted);
        } else {
            session.partStarted(true);
        }
    }

    /** The fade, to post or to take up again. */
    RampRunner fade() {
        WakePlan.Levels levels = plan.levels();
        RampRequest request = new RampRequest(session.id().musicKey(), "wake", BigDecimal.valueOf(levels.start()),
            BigDecimal.valueOf(levels.target()), null, null,
            Duration.ofMinutes(Math.max(1, levels.rampMinutes())).toMillis(), null, false);
        MusicSide side = new MusicSide(session, calls.ports(),
            () -> reachGoal(calls.now().plus(RampRunner.PATIENCE)));
        return new RampRunner(session, calls, side, request);
    }

    private boolean reachGoal(Instant deadline) {
        Instant alertAt = calls.now().plus(TRYING);
        Attempts attempts = new Attempts();
        while (!session.over()) {
            Optional<ServiceState> fresh = calls.ports().sonos().state();
            if (fresh.isPresent() && round(fresh.get(), attempts)) {
                return !session.over();
            }
            if (alertAt != null && !calls.now().isBefore(alertAt)) {
                session.alert("Wake-up still trying", "There is no wake-up music yet. liminal is still trying.");
                alertAt = null;
            }
            if (!calls.now().isBefore(deadline)) {
                session.alert("Wake-up failed", "liminal could not play your wake-up music.");
                return false;
            }
            calls.rest(session, calls.now().isBefore(attempts.graceUntil) ? LOOK : ROUND);
        }
        return false;
    }

    /** What one loop of attempts has done. */
    private static final class Attempts {

        private boolean ownPlay;
        private Instant graceUntil = Instant.MIN;
    }

    /** One round: true when the goal is met, otherwise what can bring it nearer is sent. */
    private boolean round(ServiceState state, Attempts attempts) {
        List<String> use = Rooms.onlineOf(state, plan.rooms());
        tellOfMissing(use);
        if (use.isEmpty() || session.over()) {
            return false;
        }
        session.use(use);
        if (goal.met(state, use, attempts.ownPlay)) {
            return true;
        }
        if (!calls.now().isBefore(attempts.graceUntil)) {
            unmuteThenPlay(state, use, attempts);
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

    private void unmuteThenPlay(ServiceState state, List<String> use, Attempts attempts) {
        for (String room : use) {
            if (goal.muted(state, room) && send(room, () -> calls.ports().sonos().unmute(room)).outcome()
                    == Reply.Outcome.ENDED) {
                return;
            }
        }
        if (session.over()) {
            return;
        }
        Reply reply = send(use.get(0), () -> calls.ports().sonos().playFavourite(use.get(0), plan.favourite(),
            use.subList(1, use.size()), plan.levels().start()));
        if (reply.outcome() == Reply.Outcome.DONE || reply.outcome() == Reply.Outcome.UNSURE) {
            attempts.ownPlay |= reply.outcome() == Reply.Outcome.DONE;
            attempts.graceUntil = calls.now().plus(TO_PLAY);
        }
    }

    private Reply send(String room, Supplier<CommandResult> call) {
        return calls.send(session, calls.ports().sonos(), Rooms.path(room), call);
    }
}
