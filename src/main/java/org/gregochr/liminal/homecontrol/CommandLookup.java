package org.gregochr.liminal.homecontrol;

/** What asking a service for a command found. */
public sealed interface CommandLookup {

    /**
     * The service knows the command.
     *
     * @param outcome where it has got to
     */
    record Found(CommandOutcome outcome) implements CommandLookup {
    }

    /** The service has no such command: it expired, or the service has restarted since. */
    record NotFound() implements CommandLookup {
    }

    /** No usable answer. */
    record Unavailable() implements CommandLookup {
    }
}
