package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.RampRequest;
import org.gregochr.liminal.homecontrol.ServiceState;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** A sleep's music: it is playing in the chosen rooms, or is started there, and then faded to a pause. */
final class SleepMusic {

    private static final Duration TO_PLAY = Duration.ofSeconds(20);

    private static final Duration POLL = Duration.ofSeconds(2);

    private final Session session;
    private final Calls calls;
    private final SleepPlan plan;

    SleepMusic(Session session, Calls calls, SleepPlan plan) {
        this.session = session;
        this.calls = calls;
        this.plan = plan;
    }

    void run() {
        Optional<ServiceState> fresh = calls.ports().sonos().state();
        if (session.over()) {
            return;
        }
        List<String> use = fresh.map(state -> Rooms.onlineOf(state, plan.rooms())).orElse(plan.rooms());
        if (use.isEmpty()) {
            failed("no room is online");
            return;
        }
        session.use(use);
        if (fresh.filter(this::playingThere).isEmpty() && !play()) {
            return;
        }
        fade().run(calls.now().plus(RampRunner.PATIENCE), session::partStarted);
    }

    /** The fade, to post or to take up again. */
    RampRunner fade() {
        RampRequest request = new RampRequest(session.id().musicKey(), plan.curve(), null, BigDecimal.ZERO, null,
            null, Duration.ofMinutes(plan.minutes()).toMillis(), null, true);
        return new RampRunner(session, calls, new MusicSide(session, calls.ports(), () -> true), request);
    }

    private boolean playingThere(ServiceState state) {
        String coordinator = session.rooms().get(0);
        return Rooms.playing(state, coordinator) && Rooms.grouped(state, coordinator, session.rooms());
    }

    /** Starts the favourite, once: a person is there to try again. */
    private boolean play() {
        List<String> use = session.rooms();
        Reply reply = calls.send(session, calls.ports().sonos(), Rooms.path(use.get(0)),
            () -> calls.ports().sonos().playFavourite(use.get(0), plan.favourite(), use.subList(1, use.size()), null));
        if (reply.outcome() == Reply.Outcome.ENDED) {
            return false;
        }
        if (reply.outcome() == Reply.Outcome.FAILED) {
            return failed(reply.reason());
        }
        Instant giveUp = calls.now().plus(TO_PLAY);
        while (calls.ports().sonos().state().filter(this::playingThere).isEmpty()) {
            if (!calls.now().isBefore(giveUp)) {
                return failed("it did not start playing");
            }
            if (!calls.rest(session, POLL)) {
                return false;
            }
        }
        return !session.over();
    }

    private boolean failed(String reason) {
        if (!session.over()) {
            session.tell().screens(screens -> screens.failed(session.view(), reason));
            session.partStarted(false);
        }
        return false;
    }
}
