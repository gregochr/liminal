package org.gregochr.liminal.homecontrol;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * The {@code ramp} member of a resource's state.
 *
 * @param commandId the ramp command's id
 * @param rampKey the client's key
 * @param curve the curve's name
 * @param from the resolved start value
 * @param to the end value
 * @param mirekFrom the start colour temperature, or null
 * @param mirekTo the end colour temperature, or null
 * @param durationMs the length of the curve
 * @param startAt when the curve starts
 * @param endAt when it ends
 * @param thenOff whether the room pauses or the lights go off at the end
 * @param state {@code scheduled}, {@code running}, {@code ending} or a value added later
 * @param failures how many points in a row have failed
 * @param problemType the last failed point's problem type, or null
 * @param failedStep the last failed point's step, or null
 */
public record RampMember(String commandId, String rampKey, String curve, BigDecimal from, BigDecimal to,
    Integer mirekFrom, Integer mirekTo, long durationMs, Instant startAt, Instant endAt, boolean thenOff,
    String state, int failures, String problemType, String failedStep) {
}
