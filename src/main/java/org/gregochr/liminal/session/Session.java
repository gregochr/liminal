package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.StopSignal;
import org.gregochr.liminal.model.SavedSession;

import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.stream.Collectors;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.UnaryOperator;

/** One sleep or one wake: its plan, its one changing state, what is saved of it and what it tells. */
final class Session {

    private final SessionId id;
    private final SessionPlan plan;
    private final SessionContext context;
    private final AtomicReference<SessionState> state;
    private final SavedSession saved;
    private final AtomicReference<SessionView> view;
    private final Outbox news;
    private final Saver saver;
    private final StopSignal halt = new StopSignal();
    private final CompletableFuture<Fired> kept = new CompletableFuture<>();
    private final StopSignal quiet = new StopSignal();
    private final Set<String> notStopped = ConcurrentHashMap.newKeySet();
    /** What a stop gave up on, as the state names it, until a stop of it lands. */
    private final Set<String> unstopped = ConcurrentHashMap.newKeySet();
    private final List<Session> predecessors = new CopyOnWriteArrayList<>();
    private final Set<StopSignal> overdue = ConcurrentHashMap.newKeySet();
    private final Set<String> told = ConcurrentHashMap.newKeySet();
    private final Map<String, Integer> unapplied = new ConcurrentHashMap<>();
    private final Map<String, Note> notes = new ConcurrentHashMap<>();
    private volatile StopSignal saving;
    private volatile boolean abandoned;
    private volatile boolean persisted;
    private volatile Instant pausedAt;

    Session(SessionId id, SessionPlan plan, SavedSession saved, SessionContext context) {
        this.id = id;
        this.plan = plan;
        this.saved = saved;
        this.context = context;
        this.state = new AtomicReference<>(SessionState.of(plan.rooms(),
            plan.hueGroups().stream().map(group -> group.path()).toList()));
        this.view = new AtomicReference<>(new SessionView(id, plan.userId(), null, null, null, 0));
        this.news = new Outbox(context.ports().spawner(), id.key() + " news");
        this.saver = new Saver(context.ports(), id.key() + " saves", this::write);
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

    /**
     * Keeps when a person pressed Stop and whether the lights are part of it, before anything is sent: whoever sends it
     * counts from then. In one step, so that no save holds one of the two without the other.
     */
    void pressed(Instant when, boolean lights) {
        boolean again = state.get().stopped();
        unapplied.clear();
        if (!persisted) {
            kept.complete(Fired.CANCELLED);
        }
        notStopped.clear();
        synchronized (saved) {
            saved.setStoppedAt(when);
            saved.setStopLights(lights);
            // A light an earlier press has turned off is not owed another: somebody may have turned it on since.
            saved.setLanded(again ? String.join(",", landedLights()) : "");
        }
        save();
    }

    /** The lights whose stop has landed, by the names a stop knows them by. */
    Set<String> landedLights() {
        return saved(record -> Records.list(record.getLanded())).stream().filter(name -> name.startsWith("hue:"))
            .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    /** Ends what the parts are doing, and counts the threads that will quieten these, in one change. */
    Set<String> stop(Map<String, Stops.Reason> targets) {
        SessionState before = change(now -> now.stop().ask(targets));
        unland(targets.keySet());
        halt.stop();
        StopSignal waiting = saving;
        if (waiting != null) {
            waiting.stop();
        }
        return fresh(before, targets);
    }

    /** Counts the threads that will quieten these, and says which have none yet. */
    Set<String> ask(Map<String, Stops.Reason> targets) {
        unland(targets.keySet());
        return fresh(change(now -> now.ask(targets)), targets);
    }

    /** What is asked to be quiet again is not known to be so. */
    private void unland(Set<String> targets) {
        if (saved(record -> Records.list(record.getLanded())).stream().anyMatch(targets::contains)) {
            remember(record -> {
                Set<String> landed = new LinkedHashSet<>(Records.list(record.getLanded()));
                landed.removeAll(targets);
                record.setLanded(String.join(",", landed));
            });
        }
    }

    private static Set<String> fresh(SessionState before, Map<String, Stops.Reason> targets) {
        return targets.keySet().stream().filter(target -> !before.stops().working().containsKey(target))
            .collect(Collectors.toSet());
    }

    /** Adds to one of the lists that are saved, or takes from it, and saves. */
    void keep(Function<SavedSession, String> list, BiConsumer<SavedSession, String> set, String entry,
            boolean wanted) {
        remember(record -> {
            Set<String> entries = new LinkedHashSet<>(Records.list(list.apply(record)));
            if (wanted) {
                entries.add(entry);
            } else {
                entries.remove(entry);
            }
            set.accept(record, String.join(",", entries));
        });
    }

    /** Keeps when the old session's pause came back: the state may not show it yet. */
    void paused() {
        pausedAt = ports().now();
    }

    Instant pausedAt() {
        return pausedAt;
    }

    Note note(String what) {
        return notes.getOrDefault(what, Note.NONE);
    }

    /** What is kept of the room whose saved fade is the newest: a nudge, or a move to another room, starts it anew. */
    Optional<Note> musicFade() {
        return plan.rooms().stream().map(room -> note(SessionState.music(room)))
            .filter(note -> note.ramp() != null && note.ramp().startAt() != null)
            .max(Comparator.comparing(note -> note.ramp().startAt()));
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
        keep(SavedSession::getOver, SavedSession::setOver, part, true);
    }

    boolean abandoned() {
        return abandoned;
    }

    /** For a shutdown: nothing is sent and nothing more is saved, so that it is all found again. */
    void abandon() {
        abandoned = true;
        saver.close();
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

    /**
     * An alert about the music, after a wait: a newer session may meanwhile have taken every room, leaving this one
     * only its lights, and then there is nothing of its music to tell of.
     *
     * @return whether it still had music to tell of
     */
    boolean alertMusic(String title, String body) {
        boolean has = !roomsHeld().isEmpty();
        if (has) {
            alert(title, body);
        }
        return has;
    }

    /** An alert about one room or light, after a wait: none if a newer session has taken it meanwhile. */
    void alertAbout(String name, String title, String body) {
        if (state.get().owns(name)) {
            alert(title, body);
        }
    }

    /** Says that something could not be quietened: to the screens, and once for each press and reason by push. */
    void couldNotStop(String reason, String what, String target) {
        if (unstopped.add(target)) {
            tell(screens -> screens.progress(view.get()));
        }
        if (notStopped.add(reason + what)) {
            context.alert(plan.userId(), "Could not stop",
                "liminal could not stop " + what + ". Please check it.");
        }
    }

    /** A stop of this room or light has since landed, or there is no longer anything of ours to stop there. */
    void quietened(String target) {
        if (unstopped.remove(target)) {
            tell(screens -> screens.progress(view.get()));
        }
    }

    /** The rooms and lights still held that a stop gave up on. */
    List<String> unstopped() {
        SessionState now = state.get();
        return now.dropped() ? List.of() : unstopped.stream().filter(now::owns).toList();
    }

    /** An alert that several parts would raise: the user hears it once. */
    void alertOnce(String title, String body) {
        if (told.add(title)) {
            alert(title, body);
        }
    }

    SessionView view() {
        return view.get();
    }

    /** How the screens show it, or empty if there is nothing of it to show: nothing is left that a stop would do. */
    Optional<Shown> shown() {
        SessionState now = state.get();
        Shown.Progress progress = progress(now);
        // What a stop gave up on is listed, rooms or none, until a later one lands or somebody else takes it.
        boolean nothing = now.dropped() || progress == Shown.Progress.ENDED && unstopped().isEmpty()
            && (now.rooms().isEmpty() || now.stopped());
        Integer target = plan instanceof WakePlan wake ? wake.levels().target() : null;
        SessionView seen = view.get();
        // Over, or over and being stopped again.
        if (progress == Shown.Progress.ENDED || now.endedAt() != null) {
            // When it really ended, which for one cut short is not when it was to.
            seen = new SessionView(seen.id(), seen.userId(), seen.volume(), seen.startAt(), now.endedAt(),
                seen.failures());
        }
        return nothing ? Optional.empty() : Optional.of(new Shown(seen, progress, target));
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
        SessionView before = view.get();
        SessionView after = view.updateAndGet(change);
        if (!after.equals(before)) {
            tell(screens -> screens.progress(after));
        }
    }

    void partEnded() {
        Instant now = ports().now();
        ended(change(current -> current.partEnded(now)), now);
    }

    /** A thread that was quietening a room or light is done. */
    void quietingEnded() {
        Instant now = ports().now();
        ended(change(current -> current.quietingEnded(now)), now);
    }

    private void ended(SessionState before, Instant now) {
        // A shutdown never saves an end: what it interrupts is found again.
        if (before.parts() + before.quieting() != 1 || abandoned) {
            return;
        }
        if (before.endedAt() == null) {
            remember(record -> record.setEndedAt(now));
            tell(screens -> screens.ended(view.get()));
        } else {
            // A later stop is done with it: what the screens showed as stopping may be gone.
            tell(screens -> screens.progress(view.get()));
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
            saver.save();
        }
    }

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
        saving = saver.first(deadline, insist, () -> kept.complete(Fired.UNSAVED));
        return saving;
    }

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
