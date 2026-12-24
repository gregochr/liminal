package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.Contained;
import org.gregochr.liminal.homecontrol.StopSignal;
import org.gregochr.liminal.model.WakeRun;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

/**
 * One sleep or one wake while it lives. It is stopped by a person, which sends the stop calls, or dropped, by a newer
 * session or a shutdown, after which it sends nothing.
 */
final class Session {

    private static final Logger LOG = LoggerFactory.getLogger(Session.class);

    private final SessionId id;
    private final SessionPlan plan;
    private final Tell tell;
    private final StopSignal ended = new StopSignal();
    private final StopSignal quiet = new StopSignal();
    private final AtomicReference<List<String>> rooms;
    private final AtomicReference<SessionView> view;
    private final AtomicInteger working = new AtomicInteger();
    private final AtomicInteger starting = new AtomicInteger();
    private final AtomicReference<Consumer<WakeRun.Phase>> whenStarted = new AtomicReference<>(ignored -> { });
    private final Map<String, StopCalls.Target> targets = new ConcurrentHashMap<>();
    private final Set<String> notStopped = ConcurrentHashMap.newKeySet();
    private volatile boolean adopted;
    private volatile boolean startFailed;
    private volatile Instant finishedAt;

    Session(SessionId id, SessionPlan plan, Tell tell) {
        this.id = id;
        this.plan = plan;
        this.tell = tell;
        this.rooms = new AtomicReference<>(plan.rooms());
        this.view = new AtomicReference<>(new SessionView(id, plan.userId(), null, null, null, 0));
    }

    SessionId id() {
        return id;
    }

    SessionPlan plan() {
        return plan;
    }

    Tell tell() {
        return tell;
    }

    void alert(String title, String body) {
        tell.alert(plan.userId(), title, body);
    }

    /** Tells the user, once, that something could not be stopped, however many threads find that. */
    void couldNotStop(String what) {
        if (notStopped.add(what)) {
            alert("Could not stop", "liminal could not stop " + what + ". Please check it.");
        }
    }

    /** Whether it was made again from a service's state, rather than started in this run. */
    boolean adopted() {
        return adopted;
    }

    void markAdopted() {
        adopted = true;
    }

    /** Signalled once the session is to do no more of its own work. */
    StopSignal ended() {
        return ended;
    }

    /** Signalled once the session is to send nothing at all. */
    StopSignal quiet() {
        return quiet;
    }

    boolean over() {
        return ended.stopped();
    }

    /** Whether a person stopped it, so whoever just made a call must send the stop calls again. */
    boolean toBeStopped() {
        return ended.stopped() && !quiet.stopped();
    }

    void stop() {
        ended.stop();
    }

    void drop() {
        quiet.stop();
        ended.stop();
    }

    /** A newer session takes its place: it sends nothing more, and its run is not to be taken up again. */
    void supersede() {
        boolean unfinished = starting.get() > 0 && !over();
        drop();
        if (unfinished) {
            record(WakeRun.Phase.SUPERSEDED);
        }
    }

    /** What a stop of this session sends, one for each room or group it has touched. */
    Collection<StopCalls.Target> targets() {
        return targets.values();
    }

    StopCalls.Target target(String name) {
        return targets.get(name);
    }

    void target(String resource, StopCalls.Target target) {
        targets.put(resource, target);
    }

    /** The rooms the music is meant to be in, the coordinator first. */
    List<String> rooms() {
        return rooms.get();
    }

    void use(List<String> inUse) {
        rooms.set(List.copyOf(inUse));
    }

    SessionView view() {
        return view.get();
    }

    /** Changes what the screens show, telling them only if it did change. */
    void show(UnaryOperator<SessionView> change) {
        SessionView before = view.getAndUpdate(change);
        SessionView after = view.get();
        if (!after.equals(before)) {
            tell.screens(screens -> screens.progress(after));
        }
    }

    boolean working() {
        return working.get() > 0;
    }

    /** When its last piece of work ended, or null if it never has. */
    Instant finishedAt() {
        return finishedAt;
    }

    /** Sets what hears how getting going went: running, failed or superseded. */
    void whenStarted(Consumer<WakeRun.Phase> listener) {
        whenStarted.set(listener);
    }

    void enlist() {
        working.incrementAndGet();
        starting.incrementAndGet();
    }

    /** A part has got going, or has given up trying. */
    void partStarted(boolean well) {
        startFailed |= !well;
        if (starting.decrementAndGet() == 0 && !over()) {
            record(startFailed ? WakeRun.Phase.FAILED : WakeRun.Phase.RUNNING);
        }
    }

    private void record(WakeRun.Phase phase) {
        Contained.call(Executors.callable(() -> whenStarted.get().accept(phase)), LOG,
            "Recording how a session started failed");
    }

    void partEnded(Instant now) {
        if (working.decrementAndGet() == 0) {
            finishedAt = now;
            tell.screens(screens -> screens.ended(view.get()));
        }
    }
}
