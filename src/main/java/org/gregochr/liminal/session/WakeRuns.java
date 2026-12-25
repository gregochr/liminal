package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.Contained;
import org.gregochr.liminal.homecontrol.StopSignal;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;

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

    /**
     * A firing whose settings are still being read.
     *
     * @param alarmId the alarm
     * @param firedAt when it was due
     */
    public record Waking(long alarmId, Instant firedAt) {
    }

    /** What a read of an alarm's settings found, kept apart from a read that failed. */
    private record Read(Optional<WakePlan> plan) {
    }

    private record Firing(long alarmId, long userId, Instant firedAt, StopSignal cancelled,
            CompletableFuture<Fired> result) {

        void cancel() {
            result.complete(Fired.CANCELLED);
            cancelled.stop();
        }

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
     * @return what became of it, shared by a firing that fires twice; incomplete on a shutdown
     */
    public synchronized CompletableFuture<Fired> fire(long alarmId, long userId, Instant firedAt) {
        Firing before = pending.get(alarmId);
        if (before != null && before.firedAt().equals(firedAt)) {
            return before.result();
        }
        if (before != null) {
            before.cancel();
        }
        Firing firing = new Firing(alarmId, userId, firedAt, new StopSignal(), new CompletableFuture<>());
        pending.put(alarmId, firing);
        if (!Spawner.tryStart(context.ports().spawner(), "fire " + alarmId, () -> run(firing))) {
            failed(firing);
        }
        return firing.result();
    }

    /**
     * The user's firings that have no session yet.
     *
     * @param userId the user
     * @return them
     */
    public synchronized List<Waking> waking(long userId) {
        return pending.values().stream().filter(firing -> firing.userId() == userId)
            .map(firing -> new Waking(firing.alarmId(), firing.firedAt())).toList();
    }

    /** For a shutdown: the settings are read no more, and what was waiting is left to be fired again. */
    public synchronized void close() {
        pending.values().forEach(firing -> firing.cancelled().stop());
        pending.clear();
    }

    /**
     * Stops or snoozes an alarm's wake; also for an alarm that is disabled or deleted.
     *
     * @param userId who asks: another user's wake is not touched
     * @param alarmId the alarm
     * @return what it came to
     */
    public synchronized CompletableFuture<StopOutcome> stop(long userId, long alarmId) {
        Firing firing = pending.get(alarmId);
        if (firing == null || firing.userId() != userId) {
            return engine.stopWake(userId, alarmId);
        }
        pending.remove(alarmId);
        firing.cancel();
        // There was something to stop, though no session held it yet.
        return engine.stopWake(userId, alarmId)
            .thenApply(outcome -> outcome == StopOutcome.NO_SESSION ? StopOutcome.STOPPING : outcome);
    }

    /** A firing's thread: whatever goes wrong on it, the user hears that the alarm did not ring. */
    private void run(Firing firing) {
        Object finished = Contained.call(Executors.callable(() -> ring(firing), Boolean.TRUE), LOG,
            "A wake's firing failed");
        if (finished == null) {
            failed(firing);
        }
    }

    private synchronized void failed(Firing firing) {
        // Out of the way first: whatever becomes of the telling, the alarm can be fired again.
        done(firing);
        tell(firing, "Alarm failed", "liminal could not start your alarm.");
        givenUp(firing);
    }

    /**
     * Told here, so whoever waits hears that it is given up and does not tell it again. A stopped or newer firing has
     * had its answer, and one a shutdown cut short is to have none.
     */
    private synchronized void givenUp(Firing firing) {
        if (!firing.cancelled().stopped()) {
            firing.result().complete(Fired.GIVEN_UP);
        }
    }

    /**
     * The one way a firing tells its user anything. It holds the lock a stop takes, so nothing is sent once a stop,
     * snooze or newer firing has cancelled this one, however long was waited before.
     */
    private synchronized void tell(Firing firing, String title, String body) {
        if (!firing.cancelled().stopped()) {
            context.alert(firing.userId(), title, body);
        }
    }

    private void ring(Firing firing) {
        SessionId id = SessionId.wake(firing.alarmId(), firing.firedAt());
        Boolean already = ask("saved " + firing.alarmId(), () -> context.store().exists(id.key()),
            "Whether a wake is saved could not be read; it is started all the same").within(context.ports().pause());
        if (engine.closed()) {
            done(firing);
        } else if (Boolean.TRUE.equals(already)) {
            firing.result().complete(Fired.SAVED);
            done(firing);
        } else if (!context.ports().now().isBefore(firing.deadline())) {
            missed(firing, id);
        } else {
            read(firing).ifPresent(plan -> start(firing, plan));
        }
    }

    private void missed(Firing firing, SessionId id) {
        WakePlan nothing = new WakePlan(firing.userId(), firing.alarmId(), firing.firedAt(), List.of(), null,
            List.of(), new WakePlan.Levels(0, 0, 0));
        var record = Records.of(id, nothing, firing.firedAt(), firing.deadline());
        record.setEndedAt(context.ports().now());
        Boolean added = ask("missed " + firing.alarmId(), () -> context.store().add(record),
            "A missed alarm could not be saved").within(context.ports().pause());
        if (!Boolean.FALSE.equals(added)) {
            tell(firing, "Alarm missed", "Your alarm was missed.");
        }
        givenUp(firing);
        done(firing);
    }

    private <T> StoreRead<T> ask(String name, Callable<T> read, String failure) {
        return StoreRead.start(context.ports().spawner(), name, read, LOG, failure);
    }

    /**
     * The alarm's settings, tried until the deadline; empty if there is nothing to start. A read that hangs is a
     * failed one for the telling and the deadline, and is waited for again rather than joined by another.
     */
    private Optional<WakePlan> read(Firing firing) {
        Instant since = context.ports().tick();
        boolean told = false;
        StoreRead<Read> out = settings(firing);
        while (!firing.cancelled().stopped()) {
            boolean answered = out.await(context.ports().pause(), patience(firing));
            // What a firing stopped meanwhile hears is nothing: it is neither started nor told of.
            if (firing.cancelled().stopped()) {
                break;
            }
            Read read = out.answer();
            if (read != null) {
                return found(firing, read);
            }
            if (lapsed(firing)) {
                break;
            }
            told = told || stillTrying(firing, since);
            if (answered) {
                out = again(firing);
            }
            if (out == null || Thread.currentThread().isInterrupted()) {
                break;
            }
        }
        return Optional.empty();
    }

    private StoreRead<Read> settings(Firing firing) {
        return ask("settings " + firing.alarmId(), () -> new Read(plans.wake(firing.alarmId(), firing.firedAt())),
            "An alarm's settings could not be read; it is tried again");
    }

    private Optional<WakePlan> found(Firing firing, Read read) {
        if (read.plan().isEmpty()) {
            give(firing, "Your alarm has nothing set up to play or light.");
        }
        return read.plan();
    }

    private boolean lapsed(Firing firing) {
        boolean past = !context.ports().now().isBefore(firing.deadline());
        if (past) {
            give(firing, "liminal could not read your alarm's settings.");
        }
        return past;
    }

    private boolean stillTrying(Firing firing, Instant since) {
        boolean due = Duration.between(since, context.ports().tick()).compareTo(TRYING) >= 0;
        if (due) {
            tell(firing, "Wake-up still trying", "liminal cannot read your alarm yet.");
        }
        return due;
    }

    /** The next read after one that failed, when it is time for it; null if there is to be none. */
    private StoreRead<Read> again(Firing firing) {
        try {
            context.ports().pause().await(firing.cancelled(), Fade.RETRY);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
        return firing.cancelled().stopped() ? null : settings(firing);
    }

    /** How long a read is waited for at a time: never past the deadline, if that is still to come. */
    private Duration patience(Firing firing) {
        Duration left = Duration.between(context.ports().now(), firing.deadline());
        return left.isPositive() && left.compareTo(StoreRead.BOUND) < 0 ? left : StoreRead.BOUND;
    }

    private synchronized void give(Firing firing, String why) {
        tell(firing, "Alarm failed", why);
        givenUp(firing);
        done(firing);
    }

    private synchronized void start(Firing firing, WakePlan plan) {
        if (!firing.cancelled().stopped()) {
            if (plan.lacking() != null) {
                tell(firing, "No wake-up music", plan.lacking());
                plans.startingWithout(plan);
            }
            Instant least = context.ports().now().plus(SessionEngine.LATE_DEADLINE);
            engine.startWake(plan, firing.deadline().isAfter(least) ? firing.deadline() : least)
                .thenAccept(firing.result()::complete);
            done(firing);
        }
    }

    private synchronized void done(Firing firing) {
        pending.remove(firing.alarmId(), firing);
    }
}
