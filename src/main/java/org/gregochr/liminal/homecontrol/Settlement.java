package org.gregochr.liminal.homecontrol;

/** How an {@link CommandResult.Unknown} was settled. */
public sealed interface Settlement {

    /**
     * The ramp is installed: the post is done, whatever its command says.
     *
     * @param commandId the post's command id, or null if none came back
     */
    record Installed(String commandId) implements Settlement {
    }

    /**
     * The command can no longer change anything, and this is the state read after that.
     *
     * @param outcome how it ended, or null if the service could not say
     * @param state a fresh state
     */
    record Ended(CommandOutcome outcome, ServiceState state) implements Settlement {
    }

    /** A stop was asked for, so nothing was learned. */
    record Stopped() implements Settlement {
    }

    /** The caller's deadline passed first; the command is still unsettled. */
    record TimedOut() implements Settlement {
    }
}
