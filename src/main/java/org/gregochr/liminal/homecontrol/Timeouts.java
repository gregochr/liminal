package org.gregochr.liminal.homecontrol;

import java.time.Duration;

/**
 * How long a call may take.
 *
 * @param connect to connect
 * @param overall for the whole exchange
 */
public record Timeouts(Duration connect, Duration overall) {

    /** 2 s to connect and 12 s overall: longer than the 10 s the service is asked to wait. */
    public static final Timeouts DEFAULT = new Timeouts(Duration.ofSeconds(2), Duration.ofSeconds(12));
}
