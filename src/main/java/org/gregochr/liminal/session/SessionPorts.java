package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.FollowedState;
import org.gregochr.liminal.homecontrol.HomeControlHue;
import org.gregochr.liminal.homecontrol.HomeControlSonos;
import org.gregochr.liminal.homecontrol.Pause;

import java.time.Clock;
import java.time.Instant;
import java.util.function.Function;
import java.util.function.LongSupplier;

/**
 * Everything the engine reaches the world through.
 *
 * @param sonos the sonos-service client
 * @param hue the hue-service client
 * @param followed what each service's follower last heard
 * @param clock the wall clock, for when things start, end and are due
 * @param nanos a monotonic count of nanoseconds, such as {@code System::nanoTime}, for how long things have taken
 * @param pause waiting
 * @param spawner threads
 */
public record SessionPorts(HomeControlSonos sonos, HomeControlHue hue,
        Function<ServiceKind, FollowedState> followed, Clock clock, LongSupplier nanos, Pause pause, Spawner spawner) {

    /** The time of day. */
    Instant now() {
        return clock.instant();
    }

    /** A point on the monotonic scale: only the difference between two of them means anything. */
    Instant tick() {
        return Instant.EPOCH.plusNanos(nanos.getAsLong());
    }
}
