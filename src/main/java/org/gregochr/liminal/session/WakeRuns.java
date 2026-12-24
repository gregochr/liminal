package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.Contained;
import org.gregochr.liminal.model.WakeRun;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.Executors;

/**
 * A wake from its firing: saved before the first call, taken up again after a restart while it is under 10 minutes
 * old, and otherwise reported as missed. A database that fails never keeps a wake from starting. Firing and stopping
 * take turns, so that a stop can never fall between a firing being saved and its session being started.
 */
public final class WakeRuns {

    /** How long after its firing a wake is still started. */
    static final Duration DEADLINE = Duration.ofMinutes(10);

    private static final Logger LOG = LoggerFactory.getLogger(WakeRuns.class);

    private final WakeRunStore store;
    private final SessionPlans plans;
    private final SessionEngine engine;
    private final Alerts alerts;
    private final Clock clock;

    /**
     * Makes it.
     *
     * @param store where firings are kept
     * @param plans where a wake's input comes from
     * @param engine what runs sessions
     * @param alerts what tells the user
     * @param clock the time
     */
    public WakeRuns(WakeRunStore store, SessionPlans plans, SessionEngine engine, Alerts alerts, Clock clock) {
        this.store = store;
        this.plans = plans;
        this.engine = engine;
        this.alerts = alerts;
        this.clock = clock;
    }

    /**
     * An alarm has fired, on its schedule or after a snooze. Whether it should ring at all is the caller's to decide.
     *
     * @param alarmId the alarm
     * @param userId whose it is
     * @param firedAt when it was due, which for a firing slept through is in the past
     */
    public synchronized void fire(long alarmId, long userId, Instant firedAt) {
        Instant deadline = firedAt.plus(DEADLINE);
        Boolean fresh = Contained.call(() -> store.begin(alarmId, userId, firedAt, deadline), LOG,
            "A wake could not be saved; it is started all the same");
        if (!Boolean.FALSE.equals(fresh)) {
            start(new Firing(alarmId, userId, firedAt, deadline));
        }
    }

    /** Takes up every run that was still starting when liminal last stopped. Call once, before the followers. */
    public synchronized void resume() {
        for (WakeRun run : store.unfinished()) {
            Contained.call(Executors.callable(() -> start(new Firing(run.getAlarmId(), run.getUserId(),
                run.getFiredAt(), run.getDeadline()))), LOG, "A wake could not be taken up again");
        }
    }

    /**
     * Stops or snoozes an alarm's wake; also for an alarm that is disabled or deleted.
     *
     * @param alarmId the alarm
     */
    public synchronized void stop(long alarmId) {
        Contained.call(Executors.callable(() -> store.stop(alarmId)), LOG, "A wake's stop could not be saved");
        engine.stopWake(alarmId);
    }

    private record Firing(long alarmId, long userId, Instant firedAt, Instant deadline) {
    }

    private void start(Firing firing) {
        if (!clock.instant().isBefore(firing.deadline())) {
            finish(firing, WakeRun.Phase.MISSED);
            alert(firing, "Alarm missed", "Your alarm was missed.");
            return;
        }
        Optional<WakePlan> plan = plans.wake(firing.alarmId(), firing.firedAt());
        if (plan.isEmpty()) {
            finish(firing, WakeRun.Phase.FAILED);
            alert(firing, "Alarm failed", "Your alarm has nothing set up to play or light.");
            return;
        }
        engine.startWake(plan.get(), firing.deadline(), phase -> finish(firing, phase));
    }

    private void finish(Firing firing, WakeRun.Phase phase) {
        Contained.call(Executors.callable(() -> store.finish(firing.alarmId(), firing.firedAt(), phase)), LOG,
            "A wake's progress could not be saved");
    }

    private void alert(Firing firing, String title, String body) {
        Contained.call(Executors.callable(() -> alerts.alert(firing.userId(), title, body)), LOG,
            "An alert could not be sent");
    }
}
