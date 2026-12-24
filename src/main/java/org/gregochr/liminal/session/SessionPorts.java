package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.FollowedState;
import org.gregochr.liminal.homecontrol.HomeControlHue;
import org.gregochr.liminal.homecontrol.HomeControlSonos;
import org.gregochr.liminal.homecontrol.Pause;

import java.time.Clock;
import java.util.function.Function;

/**
 * Everything the engine reaches the world through.
 *
 * @param sonos the sonos-service client
 * @param hue the hue-service client
 * @param followed what each service's follower holds
 * @param clock the time
 * @param pause waiting
 * @param spawner threads
 */
public record SessionPorts(HomeControlSonos sonos, HomeControlHue hue,
        Function<ServiceKind, FollowedState> followed, Clock clock, Pause pause, Spawner spawner) {
}
