package org.gregochr.liminal.session;

import org.gregochr.liminal.model.SavedSession;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Makes sessions again from what was saved of them, and remembers the stops pressed before they were read. It has no
 * lock of its own: the engine calls everything here under its lock, apart from {@link #askLeftOver}, which it does too.
 */
final class TakingUp {

    /** The least time a wake taken up late has to get going. */
    static final Duration LATE_DEADLINE = Duration.ofMinutes(3);

    /** What was asked to stop, and by whom: checked against whose the session turns out to be. */
    private record Owner(SessionKind kind, long id, long userId) {
    }

    private final SessionContext context;
    private final Registry registry;
    private final SessionRunner runner;
    /** Stops pressed before the saved sessions were read, to be carried out as they are. */
    private final Map<Owner, Instant> stopsToCarryOut = new HashMap<>();

    TakingUp(SessionContext context, Registry registry, SessionRunner runner) {
        this.context = context;
        this.registry = registry;
        this.runner = runner;
    }

    /** Remembers a stop of a session that may not have been read yet. */
    void stopPressed(SessionKind kind, long ownerId, long userId) {
        stopsToCarryOut.put(new Owner(kind, ownerId, userId), context.ports().now());
    }

    /** Every saved session has been read: no stop is left to carry out. */
    void forgetStops() {
        stopsToCarryOut.clear();
    }

    /** Goes on waiting for a room that an older session left: counts it, and says whether it needs a thread. */
    static boolean askLeftOver(Session older, String target, Session newer) {
        return older.ask(Map.of(target, new Stops.Reason(Stopping.Mode.LEFTOVER, newer))).contains(target);
    }

    /** Makes a saved session exist again, unless there is one of that name already. */
    void adopt(SavedSession record) {
        SessionId id = Records.id(record);
        if (registry.find(id).isPresent()) {
            return;
        }
        boolean unsaved = stoppedUnread(id, record);
        Session session = new Session(id, Records.plan(record), record, context);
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
        // Counted now and started last: none can find itself alone, and save an end before the parts are counted.
        List<String> left = askLeftOver(session, record);
        if (record.getStoppedAt() != null) {
            finishStopping(session, record);
        } else if (!ended) {
            resumeOrEnd(session, record);
        }
        left.forEach(target -> new Stopping(session).work(target, ignored -> { }));
    }

    /**
     * Marks a saved session as stopped, if that was asked for before it was read. A press on one that was stopped
     * already counts from its own time, as one made while it runs does.
     */
    private boolean stoppedUnread(SessionId id, SavedSession record) {
        Instant pressed = stopsToCarryOut.get(new Owner(id.kind(), id.ownerId(), record.getUserId()));
        if (pressed == null || record.getStartedAt().isAfter(pressed)) {
            return false;
        }
        if (record.getStoppedAt() == null) {
            // The lights are part of the stop only of a session that was still at work.
            record.setStopLights(record.getEndedAt() == null);
        } else {
            // The first press settled the lights, and one it has turned off is not owed another.
            record.setLanded(String.join(",",
                Records.list(record.getLanded()).stream().filter(name -> name.startsWith("hue:")).toList()));
        }
        record.setStoppedAt(pressed);
        return true;
    }

    /** Goes on waiting for the rooms a newer session had left behind: counts them, and says which need a thread. */
    private List<String> askLeftOver(Session session, SavedSession record) {
        return Records.list(record.getLeftOver()).stream().map(entry -> entry.split("=", 2))
            .filter(entry -> session.state().owns(entry[0])).filter(entry -> askLeftOver(session, entry[0],
                registry.all().stream().filter(newer -> newer.id().key().equals(entry[1])).findFirst().orElse(null)))
            .map(entry -> entry[0]).toList();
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
}
