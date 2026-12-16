package org.gregochr.liminal.service;

import java.util.List;

/**
 * A Hue light command was sent and did not take effect.
 *
 * <p>{@code hue-java-client} reports failure as {@code false} rather than by throwing, so
 * without this a failed command returns normally and the {@code hue} circuit breaker records
 * a success — it could never open however dead the bridge was. Throwing from inside the
 * breaker boundary is what lets the breaker see the failure.
 *
 * <p><strong>Every caller must catch this.</strong> A missed Hue command must never interrupt
 * a wake or sleep flow; the exception exists for the breaker, not for the caller's control
 * flow. Each current call site already wraps the Hue call in {@code catch (Exception)}.
 */
public class HueCommandException extends RuntimeException {

    private final List<String> failedGroupedLightIds;

    /** Creates the exception for a command that failed on the given grouped lights. */
    public HueCommandException(String command, List<String> failedGroupedLightIds) {
        super("Hue " + command + " failed for " + failedGroupedLightIds);
        this.failedGroupedLightIds = List.copyOf(failedGroupedLightIds);
    }

    public List<String> getFailedGroupedLightIds() {
        return failedGroupedLightIds;
    }
}
