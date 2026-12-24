package org.gregochr.liminal.homecontrol;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * The ramp one post asked for, so a fresh state can show it is installed.
 *
 * @param resource the resource path it was posted to, such as {@code rooms/lounge}
 * @param rampKey the session's key
 * @param startAt the post's {@code startAt}, or null if it sent none
 * @param target the post's {@code to}
 */
public record RampExpectation(String resource, String rampKey, Instant startAt, BigDecimal target) {

    /**
     * What a ramp posted to a resource will look like.
     *
     * @param resource the resource path
     * @param ramp what was posted
     * @return the expectation
     */
    public static RampExpectation of(String resource, RampRequest ramp) {
        return new RampExpectation(resource, ramp.rampKey(), ramp.startAt(), ramp.to());
    }

    /**
     * Whether a state shows this ramp installed: its {@code ramp} member is the command this post was given, or has
     * this key, target and (if one was sent) start.
     *
     * @param state the fresh state
     * @param commandId the post's command id, or null
     * @return true if it is installed
     */
    boolean installedIn(ServiceState state, String commandId) {
        RampMember ramp = state.resource(resource).map(ResourceState::ramp).orElse(null);
        if (ramp == null) {
            return false;
        }
        if (commandId != null && commandId.equals(ramp.commandId())) {
            return true;
        }
        boolean sameRamp = rampKey.equals(ramp.rampKey()) && ramp.to() != null && ramp.to().compareTo(target) == 0;
        return sameRamp && startsAsPosted(ramp);
    }

    private boolean startsAsPosted(RampMember ramp) {
        return startAt == null
            || ramp.startAt() != null && ramp.startAt().equals(startAt.truncatedTo(ChronoUnit.MILLIS));
    }
}
