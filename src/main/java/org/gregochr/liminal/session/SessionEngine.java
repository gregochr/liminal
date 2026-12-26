package org.gregochr.liminal.session;

import java.util.Optional;
import org.gregochr.liminal.model.SavedSession;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Starts, stops and takes up sessions. Nothing here waits for a service: each session's work is on its own threads.
 * A shutdown sends nothing, so deploying liminal never stops the music.
 */
public final class SessionEngine {

    /** How long after it was asked for a session is still got going. */
    static final Duration DEADLINE = Duration.ofMinutes(10);

    private final SessionContext context;
    private final Registry registry = new Registry();
    private final SessionRunner runner = new SessionRunner();
    private volatile boolean closed;
    private volatile boolean loaded;
    private final SavedSessions records;
    private final TakingUp takingUp;

    /**
     * Makes an engine.
     *
     * @param ports what it reaches the world through
     * @param alerts what tells the user
     * @param observer what hears how sessions go
     * @param store where sessions are kept
     */
    public SessionEngine(SessionPorts ports, Alerts alerts, SessionObserver observer, SessionStore store) {
        this.context = new SessionContext(ports, alerts, observer, store);
        this.records = new SavedSessions(context);
        this.takingUp = new TakingUp(context, registry, runner);
    }

    /**
     * Starts a sleep now, unless the user has one running.
     *
     * @param plan what to do
     * @return the session, or empty if it was refused
     */
    public synchronized Optional<SessionId> startSleep(SleepPlan plan) {
        if (closed || registry.of(SessionKind.SLEEP, plan.userId()).stream()
                .anyMatch(session -> session.state().live())) {
            return Optional.empty();
        }
        Instant now = context.ports().now();
        // An id is a start to the second: one already used is passed over.
        Instant started = now;
        while (registry.find(SessionId.sleep(plan.userId(), started)).isPresent()) {
            started = started.plusSeconds(1);
        }
        SessionId id = SessionId.sleep(plan.userId(), started);
        begin(session(id, plan, Records.of(id, plan, started, now.plus(DEADLINE))));
        return Optional.of(id);
    }

    /**
     * Starts a wake, once for each firing.
     *
     * @return what becomes of its first save
     */
    synchronized CompletableFuture<Fired> startWake(WakePlan plan, Instant deadline) {
        SessionId id = SessionId.wake(plan.alarmId(), plan.firedAt());
        if (closed) {
            return new CompletableFuture<>();
        }
        return registry.find(id).orElseGet(() -> {
            Session session = session(id, plan, Records.of(id, plan, plan.firedAt(), deadline));
            begin(session);
            return session;
        }).kept();
    }

    /** Whether it has been shut down, after which nothing starts. */
    boolean closed() {
        return closed;
    }

    private Session session(SessionId id, SessionPlan plan, SavedSession record) {
        return new Session(id, plan, record, context);
    }

    private void begin(Session session) {
        registry.forget(context.ports().now());
        registry.add(session).forEach(taken -> took(taken, session));
        SessionView view = session.view();
        session.tell(screens -> screens.started(view));
        runner.start(session, true);
    }

    /** Deals with what an older session is left with: one already over leaves nothing. */
    private void took(Registry.Taken taken, Session newer) {
        Session older = taken.older();
        SessionState left = older.state();
        if (left.rooms().isEmpty() && left.lights().isEmpty()) {
            older.drop();
        } else if (taken.rooms() && left.running()
                && (older.id().kind() == SessionKind.SLEEP || left.stopped())) {
            left.rooms().stream().filter(left.played()::contains).forEach(room -> {
                older.keep(SavedSession::getLeftOver, SavedSession::setLeftOver,
                    SessionState.music(room) + "=" + newer.id().key(), true);
                String target = SessionState.music(room);
                if (TakingUp.askLeftOver(older, target, newer)) {
                    new Stopping(older).work(target, ignored -> { });
                }
            });
        }
        older.save();
    }

    /**
     * Stops a user's sleep: pauses the music and turns the lights off.
     *
     * @param userId the user
     * @return what it came to
     */
    public synchronized CompletableFuture<StopOutcome> stopSleep(long userId) {
        return stop(SessionKind.SLEEP, userId, userId);
    }

    /**
     * Stops or snoozes an alarm's wake: pauses the music and cancels the light fades, leaving the lights. Another
     * user's wake of that number is not touched.
     */
    synchronized CompletableFuture<StopOutcome> stopWake(long userId, long alarmId) {
        return stop(SessionKind.WAKE, alarmId, userId);
    }

    /** Before the saved sessions are read, a stop is remembered, and is never told there was nothing to stop. */
    private CompletableFuture<StopOutcome> stop(SessionKind kind, long ownerId, long userId) {
        List<Session> theirs = registry.of(kind, ownerId).stream()
            .filter(session -> session.plan().userId() == userId).toList();
        if (loaded) {
            return stop(theirs);
        }
        takingUp.stopPressed(kind, ownerId, userId);
        return stop(theirs)
            .thenApply(outcome -> outcome == StopOutcome.NO_SESSION ? StopOutcome.STOPPING : outcome);
    }

    /** Whether the saved sessions have been read, so that what there is to stop is known. */
    public boolean loaded() {
        return loaded;
    }

    private CompletableFuture<StopOutcome> stop(List<Session> sessions) {
        Instant now = context.ports().now();
        registry.forget(now);
        StopRequest request = new StopRequest();
        List<Session> found = sessions.stream().filter(registry.all()::contains)
            .filter(session -> !session.state().dropped()).toList();
        for (Session session : found) {
            boolean atWork = session.state().atWork();
            boolean again = session.state().stopped();
            // Whether the lights are part of the stop is settled by the first press, and stays so.
            boolean lights = again ? session.saved(record -> record.isStopLights()) : atWork;
            // In memory before anything is sent, and saved after, so that a slow database delays no call.
            session.pressed(now, lights);
            request.send(session, atWork ? Stopping.Mode.LIVE : Stopping.Mode.LATE, lights,
                session.landedLights());
        }
        return request.outcome(!found.isEmpty());
    }

    /**
     * Takes up what was saved: every session that is not over exists again at once, before anything has been heard
     * from a service, so that it can be stopped. Call once, at start-up.
     */
    public void resume() {
        records.takeUp(this::adopt, this::allRead, () -> closed);
    }

    private synchronized void allRead() {
        loaded = true;
        takingUp.forgetStops();
    }

    private synchronized void adopt(SavedSession record) {
        if (!closed) {
            takingUp.adopt(record);
        }
    }

    /**
     * The sessions of a user that are doing something.
     *
     * @param userId the user
     * @return what to show of each
     */
    public synchronized List<SessionView> sessions(long userId) {
        return registry.all().stream()
            .filter(session -> session.plan().userId() == userId && session.state().live())
            .map(Session::view).toList();
    }

    /**
     * The sessions of a user that the screens show: those doing something, and those that ended but can still be
     * stopped.
     *
     * @param userId the user
     * @return them
     */
    public synchronized List<Shown> shown(long userId) {
        registry.forget(context.ports().now());
        return registry.all().stream().filter(session -> session.plan().userId() == userId)
            .flatMap(session -> session.shown().stream()).toList();
    }

    /**
     * What a stop gave up on for a user and has not since stopped: {@code sonos:<room>} and {@code hue:<path>}.
     *
     * @param userId the user
     * @return them
     */
    public synchronized List<String> unstopped(long userId) {
        registry.forget(context.ports().now());
        return registry.all().stream().filter(session -> session.plan().userId() == userId)
            .flatMap(session -> session.unstopped().stream()).distinct().sorted().toList();
    }

    /** Ends every session without sending or saving anything more. */
    public synchronized void shutdown() {
        closed = true;
        records.stopRetrying();
        registry.all().forEach(Session::abandon);
    }
}
