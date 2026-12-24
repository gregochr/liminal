package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.HueGroup;
import org.gregochr.liminal.homecontrol.LightRequest;
import org.gregochr.liminal.homecontrol.RampRequest;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;

/** A session's lights in one Hue room or zone, which go their own way: nothing here waits for the music. */
final class Lights {

    private static final int WARM_FROM = 222;

    private static final int WARM_TO = 500;

    /** A sleep's lights outlast its music by this many minutes. */
    private static final int DUSK_EXTRA_MINUTES = 10;

    private static final Duration RETRY = Duration.ofSeconds(15);

    private final Session session;
    private final Calls calls;
    private final HueGroup group;

    Lights(Session session, Calls calls, HueGroup group) {
        this.session = session;
        this.calls = calls;
        this.group = group;
    }

    void run(Instant deadline) {
        if (session.plan() instanceof WakePlan wake && !wake.levels().rises()) {
            set(wake.levels().start(), deadline);
            return;
        }
        Instant until = session.plan() instanceof WakePlan ? deadline : calls.now().plus(RampRunner.PATIENCE);
        fade().run(until, this::started);
    }

    /** The fade, to post or to take up again. */
    RampRunner fade() {
        return new RampRunner(session, calls, new LightSide(session, calls.ports(), group), request());
    }

    private RampRequest request() {
        if (session.plan() instanceof WakePlan wake) {
            WakePlan.Levels levels = wake.levels();
            return new RampRequest(session.id().lightsKey(), "wake", BigDecimal.valueOf(levels.start()),
                BigDecimal.valueOf(levels.target()), null, null,
                Duration.ofMinutes(Math.max(1, levels.rampMinutes())).toMillis(), null, false);
        }
        long minutes = ((SleepPlan) session.plan()).minutes() + DUSK_EXTRA_MINUTES;
        return new RampRequest(session.id().lightsKey(), "cubic", null, BigDecimal.ZERO, WARM_FROM, WARM_TO,
            Duration.ofMinutes(minutes).toMillis(), null, true);
    }

    /** Sets the level at once, for a wake that does not rise: a ramp from a level to itself is refused. */
    private void set(int level, Instant deadline) {
        LightRequest light = new LightRequest(true, BigDecimal.valueOf(level), null, null);
        while (!session.over()) {
            Reply reply = calls.send(session, calls.ports().hue(), group.path(),
                () -> calls.ports().hue().setLight(group, light));
            if (reply.outcome() == Reply.Outcome.DONE || reply.outcome() == Reply.Outcome.ENDED) {
                started(true);
                return;
            }
            if (!calls.now().isBefore(deadline)) {
                started(false);
                return;
            }
            calls.rest(session, RETRY);
        }
    }

    private void started(boolean well) {
        if (!well) {
            session.alert("Lights did not start", "liminal could not start the lights in " + group.key() + ".");
        }
        session.partStarted(well);
    }
}
