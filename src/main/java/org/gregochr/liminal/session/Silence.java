package org.gregochr.liminal.session;

import java.time.Duration;
import java.time.Instant;

/** A service that cannot be read is told of: nothing waits for ever, or in silence. */
final class Silence {

    private static final Duration WAKE = Duration.ofMinutes(2);

    private static final Duration SLEEP = Duration.ofMinutes(10);

    /** How long past its end a fade is tracked without a fresh read. */
    private static final Duration PAST_THE_END = Duration.ofMinutes(2);

    private final Session session;
    private final String what;
    private boolean told;

    Silence(Session session, String what) {
        this.session = session;
        this.what = what;
    }

    void heardAfter(Duration unheard) {
        Duration limit = session.plan() instanceof WakePlan ? WAKE : SLEEP;
        // Told only while anything of it is still the session's: a newer one may have taken it during the wait.
        if (!told && unheard.compareTo(limit) >= 0 && held()) {
            told = true;
            session.alert("Cannot check " + what, "liminal has not been able to reach the service that fades "
                + what + ". Please check it.");
        }
    }

    private boolean held() {
        return "the music".equals(what) ? !session.roomsHeld().isEmpty() : !session.state().lights().isEmpty();
    }

    /** Whether to stop waiting for a fade that cannot be seen. */
    boolean over(Instant end, Duration unheard) {
        return !session.ports().now().isBefore(end.plus(PAST_THE_END)) && unheard.compareTo(PAST_THE_END) >= 0;
    }
}
