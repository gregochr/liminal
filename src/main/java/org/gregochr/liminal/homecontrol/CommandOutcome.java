package org.gregochr.liminal.homecontrol;

import java.time.Instant;
import java.util.Set;

/**
 * A command's outcome, or where it has got to, as {@code GET /v1/commands/{id}} and a {@code command} event say it.
 *
 * @param commandId the command's id
 * @param command the command's name, such as {@code ramp}
 * @param status the status, such as {@code running} or {@code succeeded}; new ones may be added
 * @param cancelReason why a cancelled ramp ended, or null
 * @param byCommandId the command that cancelled it, or null
 * @param clientId the label of the caller that sent it, or null
 * @param problemType the problem of a failed command, or null
 * @param problemReason that problem's reason, or null
 * @param failedStep the step that failed, or null
 * @param finishedAt when it ended, or null while it has not
 */
public record CommandOutcome(String commandId, String command, String status, String cancelReason,
    String byCommandId, String clientId, String problemType, String problemReason, String failedStep,
    Instant finishedAt) {

    private static final Set<String> FINAL = Set.of("succeeded", "failed", "dropped_stale", "superseded", "merged",
        "cancelled", "abandoned");

    /**
     * Whether the command is over. A status added later counts once it says when it finished.
     *
     * @return true if nothing more will happen
     */
    public boolean ended() {
        return finishedAt != null || status != null && FINAL.contains(status);
    }
}
