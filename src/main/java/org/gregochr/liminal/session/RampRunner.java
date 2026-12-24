package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.CommandLookup;
import org.gregochr.liminal.homecontrol.CommandOutcome;
import org.gregochr.liminal.homecontrol.FollowedState;
import org.gregochr.liminal.homecontrol.RampMember;
import org.gregochr.liminal.homecontrol.RampRequest;
import org.gregochr.liminal.homecontrol.Reported;
import org.gregochr.liminal.homecontrol.ResourceState;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Puts a fade in place and follows it to its end, by the outcome table: it is left to end, posted again once, or
 * made to end where it should have.
 */
final class RampRunner {

    static final Duration TICK = Duration.ofSeconds(5);

    /** How long a restarted or unreadable service is waited for, past the fade's end. */
    static final Duration PATIENCE = Duration.ofMinutes(10);

    private static final Duration RETRY = Duration.ofSeconds(15);

    private static final Duration FINISH_LIMIT = Duration.ofSeconds(60);

    private static final Duration FORGOTTEN = Duration.ofSeconds(90);

    private static final Duration JUST_RESTARTED = Duration.ofMinutes(2);

    private static final int STRUGGLING = 5;

    private static final Set<String> OVER = Set.of("replaced", "overridden", "deleted", "all-off");

    private final Session session;
    private final Calls calls;
    private final Ramp ramp;
    private final RampSide side;
    private final RampRequest first;
    private Instant restartedAt;
    private Instant forgottenSince;
    private boolean reposted;
    private boolean struggling;
    private boolean done;

    RampRunner(Session session, Calls calls, RampSide side, RampRequest first) {
        this.session = session;
        this.calls = calls;
        this.side = side;
        this.first = first;
        this.ramp = new Ramp(session, calls, side, first.rampKey());
    }

    /**
     * Posts the fade and follows it.
     *
     * @param until how long posting is tried
     * @param started hears once whether it could be posted
     */
    void run(Instant until, Consumer<Boolean> started) {
        ramp.endsAt(calls.now().plusMillis(first.durationMs()));
        boolean installed = ramp.install(() -> first, until);
        if (session.over()) {
            return;
        }
        started.accept(installed);
        if (installed) {
            follow();
        } else {
            finishAtEnd();
        }
    }

    /** Takes up a fade that is already running, and follows it. */
    void takeUp(RampMember member, String epoch) {
        ramp.endsAt(calls.now().plusMillis(member.durationMs()));
        ramp.seen(member, epoch);
        follow();
    }

    private void follow() {
        while (!done && calls.rest(session, TICK)) {
            step();
        }
    }

    private void step() {
        FollowedState view = side.followed();
        Optional<RampMember> member = ramp.ours(view.resource(side.resource()));
        if (ramp.epoch() == null) {
            ramp.epoch(view.epoch());
        }
        if (member.isPresent()) {
            seen(member.get(), view);
        } else if (!Objects.equals(ramp.epoch(), view.epoch())) {
            restarted(view.epoch());
        } else {
            askHowItEnded();
        }
    }

    private void seen(RampMember member, FollowedState view) {
        ramp.seen(member, view.epoch());
        forgottenSince = null;
        side.show(member, view.resource(side.resource()).map(ResourceState::reported).orElse(null));
        if (member.failures() >= STRUGGLING && !struggling) {
            session.alert("Fade struggling", "liminal is having trouble fading " + side.what() + ".");
        }
        struggling = member.failures() >= STRUGGLING || struggling && member.failures() > 0;
    }

    private void askHowItEnded() {
        // With no id to ask about, the client answers that there is no such command.
        CommandLookup lookup = side.reads().command(ramp.commandId());
        if (session.over()) {
            return;
        }
        if (lookup instanceof CommandLookup.Found found && found.outcome().ended()) {
            ended(found.outcome());
        } else if (lookup instanceof CommandLookup.NotFound) {
            forgotten();
        } else {
            forgottenSince = null;
        }
    }

    /**
     * Nobody knows of the command and no state shows the fade, in the same run of the service. The follower may not
     * yet have seen a restart, so this is only believed after a while.
     */
    private void forgotten() {
        if (forgottenSince == null) {
            forgottenSince = calls.now();
        }
        done = !calls.now().isBefore(forgottenSince.plus(FORGOTTEN));
    }

    private void ended(CommandOutcome outcome) {
        boolean cancelled = "cancelled".equals(outcome.status());
        boolean overtaken = cancelled && OVER.contains(String.valueOf(outcome.cancelReason()));
        if ("succeeded".equals(outcome.status()) || overtaken) {
            done = true;
        } else if (cancelled && "paused".equals(outcome.cancelReason())) {
            paused();
        } else {
            again();
        }
    }

    private void paused() {
        boolean wake = session.id().kind() == SessionKind.WAKE;
        if (wake && restartedAt != null && calls.now().isBefore(restartedAt.plus(JUST_RESTARTED))) {
            rejoinAndResume();
            return;
        }
        if (wake) {
            session.alert("Wake music paused", "The wake-up music was paused.");
        }
        done = true;
    }

    private void again() {
        if (reposted) {
            finishAtEnd();
            return;
        }
        reposted = true;
        if (calls.rest(session, RETRY)) {
            resume();
        }
    }

    /** A new run of the service: wait for the resource, then put the fade back where it should be by now. */
    private void restarted(String epoch) {
        ramp.epoch(epoch);
        restartedAt = calls.now();
        if (awaitOnline() && chosen()) {
            rejoinAndResume();
        }
    }

    private void rejoinAndResume() {
        if (side.rejoin() && !session.over()) {
            resume();
        } else {
            done = true;
        }
    }

    private void resume() {
        if (!chosen()) {
            return;
        }
        if (!calls.now().isBefore(ramp.end())) {
            finish();
        } else if (!ramp.install(() -> ramp.remaining(first), ramp.end()) && !session.over()) {
            finishAtEnd();
        }
    }

    private boolean awaitOnline() {
        Instant giveUp = patience();
        while (!side.followed().resource(side.resource()).map(ResourceState::reported)
                .map(Reported::online).orElse(false)) {
            if (!calls.now().isBefore(giveUp)) {
                return abandon("could not be reached after its service restarted");
            }
            if (!calls.rest(session, TICK)) {
                return false;
            }
        }
        return true;
    }

    /** The check before anything is sent to a room again. */
    private boolean chosen() {
        Instant giveUp = patience();
        while (!session.over()) {
            RampSide.Check check = side.check();
            if (check == RampSide.Check.CHOSEN) {
                return true;
            }
            if (check == RampSide.Check.CHANGED) {
                return abandon("was left alone, because the rooms have been regrouped");
            }
            if (!calls.now().isBefore(giveUp)) {
                return abandon("could not be reached");
            }
            calls.rest(session, TICK);
        }
        return false;
    }

    private Instant patience() {
        Instant now = calls.now();
        return (now.isBefore(ramp.end()) ? ramp.end() : now).plus(PATIENCE);
    }

    private boolean abandon(String why) {
        if (!session.over()) {
            session.alert("Fade ended early", "The fade of " + side.what() + " " + why + ".");
        }
        done = true;
        return false;
    }

    private void finishAtEnd() {
        while (calls.now().isBefore(ramp.end())) {
            Duration left = Duration.between(calls.now(), ramp.end());
            if (!calls.rest(session, left.compareTo(TICK) < 0 ? left : TICK)) {
                return;
            }
        }
        finish();
    }

    private void finish() {
        if (!chosen()) {
            return;
        }
        Instant giveUp = calls.now().plus(FINISH_LIMIT);
        for (RampSide.Action action : side.finish()) {
            if (!perform(action, giveUp)) {
                break;
            }
        }
        done = true;
    }

    private boolean perform(RampSide.Action action, Instant giveUp) {
        while (!session.over()) {
            Reply reply = calls.send(session, side.reads(), action.resource(), action.call());
            if (reply.outcome() == Reply.Outcome.DONE) {
                return true;
            }
            if (!calls.now().isBefore(giveUp)) {
                session.alert("Fade did not finish", "liminal could not finish the fade of " + side.what() + ".");
                return false;
            }
            calls.rest(session, TICK);
        }
        return false;
    }
}
