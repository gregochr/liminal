package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.CommandLookup;
import org.gregochr.liminal.homecontrol.CommandOutcome;
import org.gregochr.liminal.homecontrol.ServiceReads;

import java.util.Objects;
import java.util.Set;

/** What became of a fade that was not watched for a while, read from its command rather than guessed. */
enum Gap {

    /** Somebody's act ended it: its part is over. */
    OVER,

    /** The service ran it to its end. */
    DONE,

    /** It is gone for some other reason, or there never was one. */
    OPEN,

    /** That cannot be told yet. */
    UNREAD;

    private static final Set<String> BY_SOMEBODY = Set.of("replaced", "overridden", "deleted", "all-off");

    /** Whether this reason for a cancel is somebody's doing. A change from outside is one for a light. */
    static boolean byOthers(String reason, boolean light) {
        return BY_SOMEBODY.contains(reason) || light && "external-change".equals(reason);
    }

    static Gap of(Session session, String target, ServiceReads reads, ServiceKind service) {
        Note note = session.note(target);
        if (note.commandId() == null) {
            return OPEN;
        }
        CommandLookup lookup = reads.command(note.commandId());
        if (lookup instanceof CommandLookup.Unavailable) {
            return UNREAD;
        }
        if (lookup instanceof CommandLookup.Found found) {
            return of(found.outcome(), service == ServiceKind.HUE);
        }
        // Forgotten: the same service, with the end passed, has run it out. Until the follower has heard from the
        // service at all, which run it is cannot be told.
        String epoch = session.context().followed(service).epoch();
        if (epoch == null) {
            return UNREAD;
        }
        boolean same = Objects.equals(note.epoch(), epoch);
        return same && note.ranOut(session.ports().now()) ? DONE : OPEN;
    }

    private static Gap of(CommandOutcome outcome, boolean light) {
        if (!outcome.ended()) {
            return UNREAD;
        }
        if ("succeeded".equals(outcome.status())) {
            return DONE;
        }
        String reason = String.valueOf(outcome.cancelReason());
        // A pause that names its command is another client's, as when it is seen at the time.
        boolean somebody = byOthers(reason, light) || "paused".equals(reason) && outcome.byCommandId() != null;
        return "cancelled".equals(outcome.status()) && somebody ? OVER : OPEN;
    }
}
