package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.HueGroup;
import org.gregochr.liminal.homecontrol.LightRequest;
import org.gregochr.liminal.homecontrol.RampRequest;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.function.Supplier;

/** A session's lights in one Hue room or zone, which go their own way: nothing here waits for the music. */
final class Lights {

    private static final int WARM_FROM = 222;

    private static final int WARM_TO = 500;

    private final Session session;
    private final Calls calls;
    private final HueGroup group;
    private final String name;
    private boolean told;

    Lights(Session session, Calls calls, HueGroup group) {
        this.session = session;
        this.calls = calls;
        this.group = group;
        this.name = SessionState.light(group.path());
    }

    void run() {
        Instant started = session.saved(record -> record.getStartedAt());
        Instant deadline = session.saved(record -> record.getDeadline());
        if (session.plan() instanceof WakePlan wake && !wake.levels().rises()) {
            set(wake.levels().start(), deadline);
            return;
        }
        Instant end = session.saved(record -> record.getEndsAt());
        if (session.plan() instanceof SleepPlan) {
            end = end.plus(Records.DUSK_EXTRA);
        } else {
            end = started.plus(Duration.ofMinutes(((WakePlan) session.plan()).levels().rampMinutes()));
        }
        follow(fade(started), deadline, end);
    }

    private Fade fade(Instant started) {
        Fade.Target target = new Fade.Target("the lights in " + group.key(), name, calls.ports().hue(),
            () -> session.context().followed(ServiceKind.HUE), group.path(),
            ramp -> calls.ports().hue().startRamp(group, ramp), true);
        return new Fade(session, calls, target, request(), started);
    }

    private RampRequest request() {
        if (session.plan() instanceof WakePlan wake) {
            WakePlan.Levels levels = wake.levels();
            return new RampRequest(session.id().lightsKey(), "wake", BigDecimal.valueOf(levels.start()),
                BigDecimal.valueOf(levels.target()), null, null,
                Duration.ofMinutes(Math.max(1, levels.rampMinutes())).toMillis(), null, false);
        }
        long minutes = ((SleepPlan) session.plan()).minutes() + Records.DUSK_EXTRA.toMinutes();
        return new RampRequest(session.id().lightsKey(), "cubic", null, BigDecimal.ZERO, WARM_FROM, WARM_TO,
            Duration.ofMinutes(minutes).toMillis(), null, true);
    }

    private void follow(Fade fade, Instant deadline, Instant end) {
        boolean posted = false;
        boolean broken = false;
        Silence silence = new Silence(session, "the lights");
        while (session.state().mayAct(name)) {
            if (!broken) {
                Fade.Status status = fade.tick(() -> calls.now().isBefore(end));
                if (status == Fade.Status.RUNNING) {
                    told = true;
                    show(fade);
                } else if (status == Fade.Status.BROKEN) {
                    broken = posted;
                    posted = true;
                    fade.again();
                } else if (status != Fade.Status.PENDING) {
                    return;
                }
                notStarted(deadline);
            }
            silence.heardAfter(fade.unheard());
            if (!calls.now().isBefore(end) && (broken || !fade.installed() || fade.member() == null || silence.over(end, fade.unheard()))) {
                finish();
                return;
            }
            if (!calls.rest(Fade.TICK)) {
                return;
            }
        }
    }

    /** The music's fade is what the screens show; the lights' only where there is no music. */
    private void show(Fade fade) {
        if (session.plan().rooms().isEmpty() && fade.member() != null) {
            session.show(view -> new SessionView(view.id(), view.userId(), view.volume(), fade.member().startAt(),
                fade.member().endAt(), fade.member().failures()));
        }
    }

    private void notStarted(Instant deadline) {
        if (!told && !calls.now().isBefore(deadline)) {
            told = true;
            session.alert("Lights did not start", "liminal could not start the lights in " + group.key() + ".");
        }
    }

    /** Sets the level at once, for a wake that does not rise: a ramp from a level to itself is refused. */
    private void set(int level, Instant deadline) {
        LightRequest light = new LightRequest(true, BigDecimal.valueOf(level), null, null);
        while (session.state().mayAct(name)) {
            Reply reply = send(() -> calls.ports().hue().setLight(group, light));
            if (reply.settlesAnEnd() || reply.outcome() == Reply.Outcome.ENDED) {
                return;
            }
            if (!calls.now().isBefore(deadline)) {
                notStarted(deadline);
                return;
            }
            calls.rest(Fade.RETRY);
        }
    }

    /** What does at once what the fade would have done by its end. */
    void finish() {
        if (session.plan() instanceof WakePlan wake) {
            LightRequest light = new LightRequest(true, BigDecimal.valueOf(wake.levels().target()), null, null);
            end(() -> calls.ports().hue().setLight(group, light));
        } else {
            end(() -> calls.ports().hue().off(group));
        }
    }

    private void end(Supplier<org.gregochr.liminal.homecontrol.CommandResult> call) {
        Instant since = calls.tick();
        Duration limit = session.plan() instanceof SleepPlan ? EndActions.SLEEP_LIMIT : EndActions.WAKE_LIMIT;
        while (session.state().mayAct(name)) {
            Reply reply = send(call);
            if (reply.settlesAnEnd() || reply.outcome() == Reply.Outcome.ENDED) {
                return;
            }
            if (calls.since(since).compareTo(limit) >= 0) {
                session.alert("Fade did not finish",
                    "liminal could not finish the fade of the lights in " + group.key() + ".");
                return;
            }
            calls.rest(Fade.RETRY);
        }
    }

    private Reply send(Supplier<org.gregochr.liminal.homecontrol.CommandResult> call) {
        return calls.send(name, calls.ports().hue(), group.path(), call);
    }
}
