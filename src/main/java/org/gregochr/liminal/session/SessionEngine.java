package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.Contained;
import org.gregochr.liminal.homecontrol.StopSignal;
import org.gregochr.liminal.model.SavedSession;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;

/**
 * Starts, stops and takes up sessions. Nothing here waits for a service: each session's work is on its own threads.
 * A shutdown sends nothing, so deploying liminal never stops the music.
 */
public final class SessionEngine {

    /** How long after it was asked for a session is still got going. */
    static final Duration DEADLINE = Duration.ofMinutes(10);

    /** The least time a wake taken up late has to get going. */
    static final Duration LATE_DEADLINE = Duration.ofMinutes(3);

    private static final Logger LOG = LoggerFactory.getLogger(SessionEngine.class);

    private final SessionContext context;
    private final Registry registry = new Registry();
    private final SessionRunner runner = new SessionRunner();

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
    }

    /**
     * Starts a sleep now.
     *
     * @param plan what to do
     * @return the session
     */
    public synchronized SessionId startSleep(SleepPlan plan) {
        Instant now = context.ports().now();
        SessionId id = SessionId.sleep(plan.userId(), now);
        begin(session(id, plan, Records.of(id, plan, now, now.plus(DEADLINE))));
        return id;
    }

    /** Starts a wake, once for each firing. */
    synchronized void startWake(WakePlan plan, Instant deadline) {
        SessionId id = SessionId.wake(plan.alarmId(), plan.firedAt());
        if (registry.find(id).isEmpty()) {
            begin(session(id, plan, Records.of(id, plan, plan.firedAt(), deadline)));
        }
    }

    private Session session(SessionId id, SessionPlan plan, SavedSession record) {
        return new Session(id, plan, record, context);
    }

    private void begin(Session session) {
        registry.forget(context.ports().now());
        registry.add(session).forEach(this::took);
        SessionView view = session.view();
        session.tell(screens -> screens.started(view));
        runner.start(session, true);
    }

    /** Deals with what an older session is left with. */
    private void took(Registry.Taken taken) {
        Session older = taken.older();
        SessionState left = older.state();
        if (left.rooms().isEmpty() && left.lights().isEmpty()) {
            older.drop();
        } else if (taken.rooms() && (older.id().kind() == SessionKind.SLEEP || left.stopped())) {
            Stopping stopping = new Stopping(older);
            left.rooms().stream().filter(left.played()::contains)
                .forEach(room -> stopping.music(room, Stopping.Mode.LEFTOVER, ignored -> { }));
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
        return stop(registry.of(SessionKind.SLEEP, userId));
    }

    /** Stops or snoozes an alarm's wake: pauses the music and cancels the light fades, leaving the lights. */
    synchronized CompletableFuture<StopOutcome> stopWake(long alarmId) {
        return stop(registry.of(SessionKind.WAKE, alarmId));
    }

    private CompletableFuture<StopOutcome> stop(List<Session> sessions) {
        Instant now = context.ports().now();
        registry.forget(now);
        StopRequest request = new StopRequest();
        List<Session> found = sessions.stream().filter(registry.all()::contains)
            .filter(session -> !session.state().dropped()).toList();
        for (Session session : found) {
            boolean running = session.state().running();
            session.change(SessionState::stop);
            session.halt().stop();
            // The calls go out before the stop is saved, so that a slow database does not delay them.
            request.send(session, running ? Stopping.Mode.LIVE : Stopping.Mode.LATE, running);
            session.remember(record -> record.setStoppedAt(now));
        }
        return request.outcome(!found.isEmpty());
    }

    /**
     * Takes up what was saved: every session that is not over exists again at once, before anything has been heard
     * from a service, so that it can be stopped. Call once, at start-up.
     */
    public void resume() {
        if (!load()) {
            context.ports().spawner().spawn("resume", () -> {
                do {
                    try {
                        context.ports().pause().await(new StopSignal(), Fade.RETRY);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                } while (!load());
            });
        }
    }

    private boolean load() {
        List<SavedSession> records = Contained.call(() -> context.store()
            .openOrEndedSince(context.ports().now().minus(Registry.STILL_STOPPABLE)), LOG,
            "The saved sessions could not be read; it is tried again");
        if (records == null) {
            return false;
        }
        // The newest first: a room two of them name is the later one's.
        records.reversed().forEach(record -> Contained.call(Executors.callable(() -> adopt(record)), LOG,
            "A saved session could not be taken up again"));
        return true;
    }

    private synchronized void adopt(SavedSession record) {
        SessionId id = Records.id(record);
        if (registry.find(id).isPresent()) {
            return;
        }
        Session session = session(id, Records.plan(record), record);
        session.persisted();
        Records.list(record.getPlayed()).forEach(room -> session.change(now -> now.playing(room)));
        registry.addOlder(session);
        if (record.getEndedAt() != null) {
            session.change(now -> now.over(record.getEndedAt()));
        } else if (session.roomsHeld().isEmpty() && session.state().lights().isEmpty()) {
            end(session);
        } else if (record.getStoppedAt() != null) {
            finishStopping(session);
        } else if (tooLate(record)) {
            end(session);
            session.alert(id.kind() == SessionKind.SLEEP ? "Sleep timer ended" : "Alarm missed",
                "liminal was not running when your " + (id.kind() == SessionKind.SLEEP ? "sleep timer ended."
                    : "alarm was due."));
        } else {
            takeUp(session);
        }
    }

    private void takeUp(Session session) {
        Instant now = context.ports().now();
        if (session.id().kind() == SessionKind.WAKE && session.musicStartedAt() == null) {
            Instant least = now.plus(LATE_DEADLINE);
            session.remember(record -> record.setDeadline(
                record.getDeadline().isAfter(least) ? record.getDeadline() : least));
        }
        SessionView view = session.view();
        session.tell(screens -> screens.started(view));
        runner.start(session, false);
    }

    /** A stop was saved, but liminal went before its calls were known to have landed. */
    private void finishStopping(Session session) {
        session.change(SessionState::stop);
        session.halt().stop();
        new StopRequest().send(session, Stopping.Mode.LATE, true);
        if (!session.state().running()) {
            end(session);
        }
    }

    private void end(Session session) {
        Instant now = context.ports().now();
        session.change(state -> state.over(now));
        session.remember(record -> record.setEndedAt(now));
    }

    private boolean tooLate(SavedSession record) {
        Instant now = context.ports().now();
        if (SessionKind.SLEEP.name().equals(record.getKind())) {
            return now.isAfter(record.getEndsAt().plus(Registry.STILL_STOPPABLE));
        }
        if (record.getRooms().isEmpty() || record.getMusicStartedAt() != null) {
            return !now.isBefore(record.getEndsAt().plus(WakeMusic.AT_LEAST));
        }
        return !now.isBefore(record.getStartedAt().plus(DEADLINE));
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

    /** Ends every session without sending or saving anything more. */
    public synchronized void shutdown() {
        registry.all().forEach(Session::abandon);
    }
}
