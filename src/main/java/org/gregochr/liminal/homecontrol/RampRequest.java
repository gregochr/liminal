package org.gregochr.liminal.homecontrol;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;

/**
 * A ramp to start. One body serves either service: Sonos ignores the colour temperatures.
 *
 * @param rampKey the session's key
 * @param curve {@code cubic}, {@code linear}, {@code logarithmic} or {@code wake}
 * @param from the start value, or null for the value the device has when the ramp starts
 * @param to the end value
 * @param mirekFrom the start colour temperature, or null
 * @param mirekTo the end colour temperature, or null
 * @param durationMs the length of the curve
 * @param startAt when it starts, or null for when the service accepts it; a past instant needs {@code from}
 * @param thenOff whether to pause the room or turn the lights off at the end
 */
public record RampRequest(String rampKey, String curve, BigDecimal from, BigDecimal to, Integer mirekFrom,
    Integer mirekTo, long durationMs, Instant startAt, boolean thenOff) {

    /** Refuses a ramp that lacks what every ramp needs. */
    public RampRequest {
        Objects.requireNonNull(rampKey, "rampKey");
        Objects.requireNonNull(curve, "curve");
        Objects.requireNonNull(to, "to");
    }
}
