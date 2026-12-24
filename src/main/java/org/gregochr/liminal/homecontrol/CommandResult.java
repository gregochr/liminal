package org.gregochr.liminal.homecontrol;

/**
 * What became of a command, so that no caller reads a status code. The mapping from the service's answers is total:
 * whatever is not known to be one of the first three is {@link Unknown}.
 */
public sealed interface CommandResult {

    /**
     * The command was carried out, or a ramp was installed.
     *
     * @param commandId the command's id, or null if the answer carried none
     */
    record Done(String commandId) implements CommandResult {
    }

    /**
     * The command certainly changed nothing, so it may be sent again at once.
     *
     * @param reason a short machine-readable cause, such as {@code connection-refused} or {@code stale}
     */
    record NotApplied(String reason) implements CommandResult {
    }

    /**
     * The service says it will not do this. It may still be temporary: just after a restart a service answers 404 for
     * a good favourite until it has read its list.
     *
     * @param reason the problem's reason or type, such as {@code unplayable} or {@code unknown-resource}
     * @param commandId the command's id, or null
     */
    record Refused(String reason, String commandId) implements CommandResult {
    }

    /**
     * The command may or may not have been applied. It must be settled (see {@link Settler}) before anything is sent
     * again.
     *
     * @param reason what was seen
     * @param commandId the command's id, or null if none came back
     * @param ended whether the answer itself said the command had ended, so it can no longer change anything
     */
    record Unknown(String reason, String commandId, boolean ended) implements CommandResult {

        /**
         * A command that may still be running.
         *
         * @param reason what was seen
         * @param commandId the command's id, or null
         */
        public Unknown(String reason, String commandId) {
            this(reason, commandId, false);
        }
    }
}
