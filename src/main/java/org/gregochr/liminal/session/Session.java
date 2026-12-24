package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.Contained;
import org.gregochr.liminal.homecontrol.StopSignal;
import org.gregochr.liminal.model.SavedSession;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.UnaryOperator;

/** One sleep or one wake: its plan, its one changing state, what is saved of it and what it tells. */
final class Session {

    private static final Logger LOG = LoggerFactory.getLogger(Session.class);

    private final SessionId id;
    private final SessionPlan plan;
    private final SessionContext context;
    private final AtomicReference<SessionState> state;
    private final SavedSession saved;
    private final AtomicReference<SessionView> view;
    private final Outbox news;
    private final Outbox saves;
    private final StopSignal halt = new StopSignal();
    private final CompletableFuture<Fired> kept = new CompletableFuture<>();
    private final StopSignal quiet = new StopSignal();
    private final Set<String> notStopped = ConcurrentHashMap.newKeySet();
    private final List<Session> predecessors = new CopyOnWriteArrayList<>();
    private final Set<StopSignal> overdue = ConcurrentHashMap.newKeySet();
    private final Map<String, Integer> unapplied = new ConcurrentHashMap<>();
    private final Map<String, Note> notes = new ConcurrentHashMap<>();
    private volatile StopSignal saving;
    private volatile boolean abandoned;
    private volatile boolean persisted;

    Session(SessionId id, SessionPlan plan, SavedSession saved, SessionContext context) {
        this.id = id;
        this.plan = plan;
        this.saved = saved;
        this.context = context;
        this.state = new AtomicReference<>(SessionState.of(plan.rooms(),
            plan.hueGroups().stream().map(group -> group.path()).toList()));
        this.view = new AtomicReference<>(new SessionView(id, plan.userId(), null, null, null, 0));
        this.news = new Outbox(context.ports().spawner(), id.key() + " news");
        this.saves = new Outbox(context.ports().spawner(), id.key() + " saves");
        this.notes.putAll(Note.read(saved.getFades()));
    }

    SessionId id() {
        return id;
    }

    SessionPlan plan() {
        return plan;
    }

    SessionContext context() {
        return context;
    }

    SessionPorts ports() {
        return context.ports();
    }

    SessionState state() {
        return state.get();
    }

    /** Changes the state in one step, and returns what it was before. */
    SessionState change(UnaryOperator<SessionState> change) {
        return state.getAndUpdate(change);
    }

    /** Signalled once no part has anything of its own left to do. */
    StopSignal halt() {
        return halt;
    }

    /** Signalled once the session is to send nothing at all. */
    StopSignal quiet() {
        return quiet;
    }

    /** Sessions that had some of this one's rooms, whose calls on the wire it waits for. */
    List<Session> predecessors() {
        return predecessors;
    }

    /** The older sessions' calls that did not come back within the handover. */
    Set<StopSignal> overdue() {
        return overdue;
    }

    /** How bright each light was when an off of the current stop was not applied to it. */
    Map<String, Integer> unapplied() {
        return unapplied;
    }

    /** A person has stopped it: nothing of its own waits any longer, its first save included. */
    void stop() {
        unapplied.clear();
        change(SessionState::stop);
        if (!persisted) {
            kept.complete(Fired.CANCELLED);
        }
        halt.stop();
        StopSignal waiting = saving;
        if (waiting != null) {
            waiting.stop();
        }
    }

    Note note(String what) {
        return notes.getOrDefault(what, Note.NONE);
    }

    /** Keeps what was seen of a fade on a room or light, saving it if it is new. */
    void note(String what, UnaryOperator<Note> change) {
        Note before = note(what);
        Note after = change.apply(before);
        if (!after.equals(before)) {
            notes.put(what, after);
            save();
        }
    }

    /** Whether this part was saved as over. */
    boolean settled(String part) {
        return saved(record -> Records.list(record.getOver()).contains(part));
    }

    /** A part has ended for good: a restart does not start it again. */
    void settle(String part) {
        remember(record -> {
            Set<String> over = new LinkedHashSet<>(Records.list(record.getOver()));
            over.add(part);
            record.setOver(String.join(",", over));
        });
    }

    boolean abandoned() {
        return abandoned;
    }

    /** For a shutdown: nothing is sent and nothing more is saved, so that it is all found again. */
    void abandon() {
        abandoned = true;
        drop();
    }

    /** Completes once it is known what became of its first save; never, if the app shuts down first. */
    CompletableFuture<Fired> kept() {
        return kept;
    }

    void drop() {
        if (!abandoned) {
            kept.complete(Fired.CANCELLED);
        }
        change(SessionState::drop);
        quiet.stop();
        halt.stop();
    }

    /** Sends a push on a thread of its own. Nothing but "could not stop" is said once a person has stopped it. */
    void alert(String title, String body) {
        SessionState now = state.get();
        if (!now.stopped() && !now.dropped()) {
            context.alert(plan.userId(), title, body);
        }
    }

    /** Tells the user, once, that something could not be stopped, however many find that. */
    void couldNotStop(String what) {
        if (notStopped.add(what)) {
            context.alert(plan.userId(), "Could not stop",
                "liminal could not stop " + what + ". Please check it.");
        }
    }

    SessionView view() {
        return view.get();
    }

    /** How the screens show it, or empty if there is nothing of it to show: nothing is left that a stop would do. */
    Optional<Shown> shown() {
        SessionState now = state.get();
        Shown.Progress progress = progress(now);
        boolean nothing = now.dropped() || progress == Shown.Progress.ENDED
            && (now.rooms().isEmpty() || now.stopped() && notStopped.isEmpty());
        Integer target = plan instanceof WakePlan wake ? wake.levels().target() : null;
        return nothing ? Optional.empty() : Optional.of(new Shown(view.get(), progress, target));
    }

    private Shown.Progress progress(SessionState now) {
        if (!now.running()) {
            return Shown.Progress.ENDED;
        }
        if (now.stopped()) {
            return Shown.Progress.STOPPING;
        }
        boolean gettingGoing = !now.rooms().isEmpty() && musicStartedAt() == null && !settled("music");
        return gettingGoing ? Shown.Progress.STARTING : Shown.Progress.RUNNING;
    }

    /** Tells the screens, in order and on their own thread. */
    void tell(Consumer<SessionObserver> what) {
        news.add(() -> what.accept(context.observer()));
    }

    /** Changes what the screens show, telling them only if it did change. */
    void show(UnaryOperator<SessionView> change) {
        SessionView before = view.getAndUpdate(change);
        SessionView after = view.get();
        if (!after.equals(before)) {
            tell(screens -> screens.progress(after));
        }
    }

    /** A part is over; the last one to be so ends the session. */
    void partEnded() {
        Instant now = ports().now();
        SessionState before = change(current -> current.partEnded(now));
        // A shutdown never saves an end: what it interrupts is found again.
        if (before.parts() == 1 && before.endedAt() == null && !abandoned) {
            remember(record -> record.setEndedAt(now));
            tell(screens -> screens.ended(view.get()));
        }
    }

    /** What is saved of it, as it now stands. */
    SavedSession record() {
        SessionState now = state.get();
        synchronized (saved) {
            SavedSession copy = saved.toBuilder().build();
            copy.setPlayed(String.join(",", now.played()));
            copy.setRooms(String.join(",", now.rooms()));
            copy.setLights(String.join(",", now.lights()));
            copy.setFades(Note.write(notes));
            return copy;
        }
    }

    /** Changes what is saved of it, and saves that, on the saving thread. */
    void remember(Consumer<SavedSession> change) {
        synchronized (saved) {
            change.accept(saved);
        }
        save();
    }

    void save() {
        if (!abandoned) {
            saves.add(() -> Contained.call(Executors.callable(this::write, Boolean.TRUE), LOG,
                "A session could not be saved"));
        }
    }

    /** Whether it has been saved at least once. */
    boolean stored() {
        return persisted;
    }

    /** It is in the database already, having been read from there. */
    void persisted() {
        persisted = true;
        kept.complete(Fired.SAVED);
    }

    /** Only ever run on the saving thread, or before it has anything to do. */
    private void write() {
        if (persisted) {
            context.store().update(record());
        } else {
            context.store().add(record());
            persisted = true;
        }
        kept.complete(Fired.SAVED);
    }

    /** A time out of what is saved of it. */
    <T> T saved(Function<SavedSession, T> what) {
        synchronized (saved) {
            return what.apply(saved);
        }
    }

    /**
     * Saves it for the first time, trying again until the deadline.
     *
     * @return signalled once it has been saved or given up on
     */
    StopSignal saveNew(Instant deadline, boolean insist) {
        StopSignal done = new StopSignal();
        saving = done;
        saves.add(() -> {
            boolean written = attempt();
            if (!written && !insist) {
                done.stop();
            }
            while (!written && ports().now().isBefore(deadline) && pause()) {
                written = attempt();
            }
            if (!written && !quiet.stopped()) {
                kept.complete(Fired.UNSAVED);
            }
            done.stop();
        });
        return done;
    }

    private boolean attempt() {
        return Boolean.TRUE.equals(Contained.call(Executors.callable(this::write, Boolean.TRUE), LOG,
            "A session could not be saved; it is tried again"));
    }

    private boolean pause() {
        try {
            ports().pause().await(quiet, Fade.RETRY);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
        return !quiet.stopped();
    }

    /** The rooms still this session's, the coordinator first. */
    List<String> roomsHeld() {
        return state.get().rooms();
    }

    /** The favourite its music is: for a sleep that found music already playing, what that was. */
    String favourite() {
        return saved(SavedSession::getFavourite);
    }

    /** When its music first played, or null. */
    Instant musicStartedAt() {
        return saved(SavedSession::getMusicStartedAt);
    }
}
