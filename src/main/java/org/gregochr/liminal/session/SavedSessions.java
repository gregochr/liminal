package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.Contained;
import org.gregochr.liminal.homecontrol.StopSignal;
import org.gregochr.liminal.model.SavedSession;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * What a start-up reads of the database. Neither the read nor the clearing out holds it up for longer than a bound: a
 * database may hang rather than fail.
 */
final class SavedSessions {

    /** How long an ended session is kept. */
    private static final Duration KEPT = Duration.ofDays(30);

    private static final Logger LOG = LoggerFactory.getLogger(SavedSessions.class);

    private final SessionContext context;
    private final StopSignal retrying = new StopSignal();

    /** The read that is out, if any: there is never a second. */
    private StoreRead<List<SavedSession>> reading;

    SavedSessions(SessionContext context) {
        this.context = context;
    }

    private void adopt(SavedSession record, Consumer<SavedSession> adopt) {
        Object taken = Contained.call(Executors.callable(() -> adopt.accept(record), Boolean.TRUE), LOG,
            "A saved session could not be taken up again");
        if (taken == null) {
            context.alert(record.getUserId(), "Something went wrong",
                "liminal could not take up your session again. Please check your rooms and lights.");
        }
    }

    /**
     * Takes up what was saved, and where that cannot be done now, tries again on a thread of its own, until it is done
     * or the engine is closed.
     */
    void takeUp(Consumer<SavedSession> adopt, Runnable allRead, BooleanSupplier closed) {
        if (!takeUpOnce(adopt, allRead)) {
            context.ports().spawner().spawn("resume", () -> {
                do {
                    try {
                        context.ports().pause().await(retrying, Fade.RETRY);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                } while (!closed.getAsBoolean() && !takeUpOnce(adopt, allRead));
            });
        }
    }

    /** Ends the wait before another try: the engine is closed. */
    void stopRetrying() {
        retrying.stop();
    }

    /**
     * Hands over every saved session that may still matter, the newest first: a room two of them name is the later
     * one's. Then says they are all in, and clears out the old ones.
     *
     * @return false if they could not be read, or have not been yet, which is tried again
     */
    private boolean takeUpOnce(Consumer<SavedSession> adopt, Runnable allRead) {
        if (reading == null) {
            reading = StoreRead.start(context.ports().spawner(), "saved sessions", () -> context.store()
                .openOrEndedSince(context.ports().now().minus(Registry.STILL_STOPPABLE)), LOG,
                "The saved sessions could not be read; it is tried again");
        }
        if (!reading.await(context.ports().pause(), StoreRead.BOUND)) {
            LOG.warn("The saved sessions have not been read yet");
            return false;
        }
        List<SavedSession> found = reading.answer();
        reading = null;
        if (found == null) {
            return false;
        }
        found.reversed().forEach(record -> adopt(record, adopt));
        allRead.run();
        StoreRead.start(context.ports().spawner(), "old sessions", Executors.callable(
            () -> context.store().deleteEndedBefore(context.ports().now().minus(KEPT))), LOG,
            "Old sessions could not be deleted").within(context.ports().pause());
        return true;
    }
}
