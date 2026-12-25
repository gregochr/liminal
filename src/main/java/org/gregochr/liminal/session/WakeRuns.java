package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.Contained;
import org.gregochr.liminal.homecontrol.StopSignal;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/**
 * A wake from its firing: its settings are read, again and again if need be, and the session is started. Firing and
 * stopping take turns over what is in memory, so that a stop can never fall between the two.
 */
public final class WakeRuns {

    private static final Logger LOG = LoggerFactory.getLogger(WakeRuns.class);

    private static final Duration TRYING = Duration.ofSeconds(60);

    private final SessionEngine engine;
    private final SessionContext context;
    private final WakePlans plans;
    private final Map<Long, Firing> pending = new HashMap<>();

    /**
     * Makes it.
     *
     * @param engine what runs sessions
     * @param ports what the engine reaches the world through
     * @param alerts what tells the user
     * @param store where sessions are kept
     * @param plans where a wake's settings come from
     */
    public WakeRuns(SessionEngine engine, SessionPorts ports, Alerts alerts, SessionStore store, WakePlans plans) {
        this.engine = engine;
        this.context = new SessionContext(ports, alerts, null, store);
        this.plans = plans;
    }

    /** What a read of an alarm's settings found, kept apart from a read that failed. */
    private record Read(Optional<WakePlan> plan) {
    }

    private record Firing(long alarmId, long userId, Instant firedAt, StopSignal cancelled) {

        Instant deadline() {
            return firedAt.plus(SessionEngine.DEADLINE);
        }
    }

    /**
     * An alarm has fired, on its schedule or after a snooze. Whether it should ring at all is the caller's to decide.
     *
     * @param alarmId the alarm
     * @param userId whose it is
     * @param firedAt when it was due, which for a firing slept through is in the past
     */
    public synchronized void fire(long alarmId, long userId, Instant firedAt) {
        Firing before = pending.get(alarmId);
        if (before != null && before.firedAt().equals(firedAt)) {
            return;
        }
        if (before != null) {
            before.cancelled().stop();
        }
        Firing firing = new Firing(alarmId, userId, firedAt, new StopSignal());
        pending.put(alarmId, firing);
        context.ports().spawner().spawn("fire " + alarmId, () -> run(firing));
    }

    /**
     * Stops or snoozes an alarm's wake; also for an alarm that is disabled or deleted.
     *
     * @param alarmId the alarm
     * @return what it came to
     */
    public synchronized CompletableFuture<StopOutcome> stop(long alarmId) {
        Firing firing = pending.remove(alarmId);
        if (firing != null) {
            firing.cancelled().stop();
        }
        return engine.stopWake(alarmId);
    }

    private void run(Firing firing) {
        SessionId id = SessionId.wake(firing.alarmId(), firing.firedAt());
        Boolean already = Contained.call(() -> context.store().exists(id.key()), LOG,
            "Whether a wake is saved could not be read; it is started all the same");
        if (engine.closed() || Boolean.TRUE.equals(already)) {
            done(firing);
        } else if (!context.ports().now().isBefore(firing.deadline())) {
            missed(firing, id);
        } else {
            read(firing).ifPresent(plan -> start(firing, plan));
        }
    }

    private void missed(Firing firing, SessionId id) {
        WakePlan nothing = new WakePlan(firing.userId(), firing.alarmId(), firing.firedAt(), java.util.List.of(), null,
            java.util.List.of(), new WakePlan.Levels(0, 0, 0));
        var record = Records.of(id, nothing, firing.firedAt(), firing.deadline());
        record.setEndedAt(context.ports().now());
        if (!Boolean.FALSE.equals(Contained.call(() -> context.store().add(record), LOG,
                "A missed alarm could not be saved"))) {
            context.alert(firing.userId(), "Alarm missed", "Your alarm was missed.");
        }
        done(firing);
    }

    /** The alarm's settings, tried until the deadline; empty if there is nothing to start. */
    private Optional<WakePlan> read(Firing firing) {
        Instant since = context.ports().tick();
        boolean told = false;
        while (!firing.cancelled().stopped()) {
            Read read = Contained.call(() -> new Read(plans.wake(firing.alarmId(), firing.firedAt())), LOG,
                "An alarm's settings could not be read; it is tried again");
            if (read != null) {
                if (read.plan().isEmpty()) {
                    give(firing, "Your alarm has nothing set up to play or light.");
                }
                return read.plan();
            }
            if (!context.ports().now().isBefore(firing.deadline())) {
                give(firing, "liminal could not read your alarm's settings.");
                return Optional.empty();
            }
            if (!told && Duration.between(since, context.ports().tick()).compareTo(TRYING) >= 0) {
                told = true;
                context.alert(firing.userId(), "Wake-up still trying", "liminal cannot read your alarm yet.");
            }
            try {
                context.ports().pause().await(firing.cancelled(), Fade.RETRY);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return Optional.empty();
            }
        }
        return Optional.empty();
    }

    private synchronized void give(Firing firing, String why) {
        context.alert(firing.userId(), "Alarm failed", why);
        done(firing);
    }

    private synchronized void start(Firing firing, WakePlan plan) {
        if (!firing.cancelled().stopped()) {
            Instant least = context.ports().now().plus(SessionEngine.LATE_DEADLINE);
            engine.startWake(plan, firing.deadline().isAfter(least) ? firing.deadline() : least);
            done(firing);
        }
    }

    private synchronized void done(Firing firing) {
        pending.remove(firing.alarmId(), firing);
    }
}
