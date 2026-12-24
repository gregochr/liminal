package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.Contained;
import org.gregochr.liminal.homecontrol.FollowedState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.Executors;

/** What every session of an engine shares. */
record SessionContext(SessionPorts ports, Alerts alerts, SessionObserver observer, SessionStore store) {

    private static final Logger LOG = LoggerFactory.getLogger(SessionContext.class);

    FollowedState followed(ServiceKind service) {
        return ports.followed().apply(service);
    }

    /** Sends a push on a thread of its own, so that a slow one delays nothing. */
    void alert(long userId, String title, String body) {
        LOG.warn("{}: {}", title, body);
        ports.spawner().spawn("alert", () -> Contained.call(
            Executors.callable(() -> alerts.alert(userId, title, body)), LOG, "An alert could not be sent"));
    }
}
