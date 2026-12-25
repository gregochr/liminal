package org.gregochr.liminal.session;

import java.util.Optional;
import org.gregochr.liminal.homecontrol.Contained;
import org.gregochr.liminal.homecontrol.StopSignal;
import org.gregochr.liminal.model.SavedSession;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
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

    /** How long an ended session is kept. */
    private static final Duration KEPT = Duration.ofDays(30);

    private static final Logger LOG = LoggerFactory.getLogger(SessionEngine.class);

    private final SessionContext context;
    private final Registry registry = new Registry();
    private final SessionRunner runner = new SessionRunner();
    private volatile boolean closed;
    private volatile boolean loaded;
    /** Stops pressed before the saved sessions were read, to be carried out as they are. */
    private final Map<Owner, Instant> stopsToCarryOut = new HashMap<>();
    private final StopSignal retrying = new StopSignal();

    /** What was asked to stop, and by whom: checked against whose the session turns out to be. */
    private record Owner(SessionKind kind, long id, long userId) {
    }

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
                leftOver(older, SessionState.music(room), newer);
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
        stopsToCarryOut.put(new Owner(kind, ownerId, userId), context.ports().now());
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
            // Once it is over, a press touches no light but those a stop still owes, whatever is still being tried.
            boolean over = session.state().endedAt() != null;
            boolean running = !over && session.state().running();
            Set<String> spared = over ? session.notOwed() : Set.of();
            boolean lights = running || over && spared.size() < session.plan().hueGroups().size();
            // In memory before anything is sent, and saved after, so that a slow database delays no call.
            session.pressed(now);
            // Kept as landed, so that a restart leaves them alone too.
            session.remember(record -> {
                record.setStopLights(lights);
                record.setLanded(String.join(",", spared));
            });
            request.send(session, running ? Stopping.Mode.LIVE : Stopping.Mode.LATE, lights, spared);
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
                        context.ports().pause().await(retrying, Fade.RETRY);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                } while (!closed && !load());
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
        allRead();
        Contained.call(Executors.callable(() -> context.store().deleteEndedBefore(context.ports().now().minus(KEPT))),
            LOG, "Old sessions could not be deleted");
        return true;
    }

    private synchronized void allRead() {
        loaded = true;
        stopsToCarryOut.clear();
    }

    /** Marks a saved session as stopped, if that was asked for before it was read. */
    private boolean stoppedUnread(SessionId id, SavedSession record) {
        Instant pressed = stopsToCarryOut.get(new Owner(id.kind(), id.ownerId(), record.getUserId()));
        if (pressed == null || record.getStoppedAt() != null || record.getStartedAt().isAfter(pressed)) {
            return false;
        }
        record.setStoppedAt(pressed);
        // The lights are part of the stop only of a session that was still at work.
        record.setStopLights(record.getEndedAt() == null);
        return true;
    }

    private synchronized void adopt(SavedSession record) {
        SessionId id = Records.id(record);
        if (closed || registry.find(id).isPresent()) {
            return;
        }
        boolean unsaved = stoppedUnread(id, record);
        Session session = session(id, Records.plan(record), record);
        session.persisted();
        if (unsaved) {
            session.save();
        }
        Records.list(record.getPlayed()).forEach(room -> session.change(now -> now.playing(room)));
        registry.addOlder(session);
        boolean ended = record.getEndedAt() != null;
        if (ended) {
            session.change(now -> now.over(record.getEndedAt()));
        }
        if (session.roomsHeld().isEmpty() && session.state().lights().isEmpty()) {
            if (!ended) {
                end(session);
            }
            return;
        }
        resumeLeftOver(session, record);
        if (record.getStoppedAt() != null) {
            finishStopping(session, record);
        } else if (!ended) {
            resumeOrEnd(session, record);
        }
    }

    /** Goes on waiting for the rooms a newer session had left behind. */
    private void resumeLeftOver(Session session, SavedSession record) {
        Records.list(record.getLeftOver()).stream().map(entry -> entry.split("=", 2))
            .filter(entry -> session.state().owns(entry[0])).forEach(entry -> leftOver(session, entry[0],
                registry.all().stream().filter(newer -> newer.id().key().equals(entry[1])).findFirst().orElse(null)));
    }

    private static void leftOver(Session older, String target, Session newer) {
        if (older.ask(Map.of(target, new Stops.Reason(Stopping.Mode.LEFTOVER, newer))).contains(target)) {
            new Stopping(older).work(target, ignored -> { });
        }
    }

    private void finishStopping(Session session, SavedSession record) {
        boolean ended = record.getEndedAt() != null;
        session.stop(Map.of());
        if (context.ports().now().isBefore(record.getStoppedAt().plus(Registry.STILL_STOPPABLE))) {
            new StopRequest().send(session, Stopping.Mode.LATE, record.isStopLights(),
                Set.copyOf(Records.list(record.getLanded())));
        }
        if (!ended && !session.state().running()) {
            end(session);
        }
    }

    private void resumeOrEnd(Session session, SavedSession record) {
        if (!tooLate(record)) {
            takeUp(session);
            return;
        }
        end(session);
        if (session.id().kind() == SessionKind.SLEEP) {
            session.alert("Sleep timer ended", "liminal was not running when your sleep timer ended.");
        } else if (record.getMusicStartedAt() != null || session.settled("music")) {
            session.alert("Wake-up ended", "Your alarm rang, and its wake-up ended while liminal was not running.");
        } else {
            session.alert("Alarm missed", "liminal was not running when your alarm was due.");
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
        // A wake whose music is over was not missed: its lights go on.
        if (record.getRooms().isEmpty() || record.getMusicStartedAt() != null
                || Records.list(record.getOver()).contains("music")) {
            return !now.isBefore(record.getEndsAt().plus(WakeMusic.AT_LEAST));
        }
        return !now.isBefore(record.getDeadline());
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
        retrying.stop();
        registry.all().forEach(Session::abandon);
    }
}
