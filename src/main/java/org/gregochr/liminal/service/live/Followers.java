package org.gregochr.liminal.service.live;

import org.gregochr.liminal.homecontrol.FollowedState;
import org.gregochr.liminal.homecontrol.HomeControlEvents;
import org.gregochr.liminal.service.ServiceName;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.Map;

/** The two services' followers, and for how long each has been out of reach. */
public class Followers implements AutoCloseable {

    /** How long a service is out of reach before a banner says so. */
    static final Duration PATIENCE = Duration.ofSeconds(30);

    private final Map<ServiceName, HomeControlEvents> followers = new EnumMap<>(ServiceName.class);
    private final Map<ServiceName, Instant> downSince = new EnumMap<>(ServiceName.class);
    private final Clock clock;

    /** Makes it from a follower for each service, not yet started. */
    public Followers(HomeControlEvents sonos, HomeControlEvents hue, Clock clock) {
        followers.put(ServiceName.SONOS, sonos);
        followers.put(ServiceName.HUE, hue);
        this.clock = clock;
    }

    /** Starts following both. */
    public void start() {
        followers.values().forEach(HomeControlEvents::start);
    }

    /** What a service's follower last heard. */
    public FollowedState view(ServiceName service) {
        return followers.get(service).view();
    }

    /** Notes which services are in reach now. */
    public synchronized void watch() {
        followers.forEach((service, follower) -> {
            if (follower.connected()) {
                downSince.remove(service);
            } else {
                downSince.putIfAbsent(service, clock.instant());
            }
        });
    }

    /** Whether a service has been out of reach for half a minute or more. */
    public synchronized boolean unreachable(ServiceName service) {
        watch();
        Instant since = downSince.get(service);
        return since != null && !clock.instant().isBefore(since.plus(PATIENCE));
    }

    @Override
    public void close() {
        followers.values().forEach(HomeControlEvents::close);
    }
}
