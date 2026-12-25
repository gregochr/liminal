package org.gregochr.liminal.homecontrol;

import java.time.Instant;

/**
 * A command as {@code GET /v1/commands} lists it: who asked for what, and when.
 *
 * @param command the command's name, such as {@code pause}
 * @param clientId the label of the caller that sent it, or null
 * @param status how it ended, such as {@code succeeded}, or null
 * @param at when it ended, or when it was accepted while it has not
 */
public record ListedCommand(String command, String clientId, String status, Instant at) {
}
