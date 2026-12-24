package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.Contained;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.Executors;
import java.util.function.Consumer;

/** Speaks to the user and the screens; nothing that fails here reaches a session. */
final class Tell {

    private static final Logger LOG = LoggerFactory.getLogger(Tell.class);

    private final Alerts alerts;
    private final SessionObserver observer;

    Tell(Alerts alerts, SessionObserver observer) {
        this.alerts = alerts;
        this.observer = observer;
    }

    void alert(long userId, String title, String body) {
        LOG.warn("{}: {}", title, body);
        contained(() -> alerts.alert(userId, title, body));
    }

    void screens(Consumer<SessionObserver> news) {
        contained(() -> news.accept(observer));
    }

    private static void contained(Runnable work) {
        Contained.call(Executors.callable(work), LOG, "Telling about a session failed");
    }
}
