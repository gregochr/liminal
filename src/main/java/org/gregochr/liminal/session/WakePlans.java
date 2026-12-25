package org.gregochr.liminal.session;

import java.time.Instant;
import java.util.Optional;

/** Reads an alarm's settings when it fires. Nothing is read again once a session has started. */
@FunctionalInterface
public interface WakePlans {

    /**
     * The alarm's settings for a firing. It throws if they cannot be read, which is tried again.
     *
     * @param alarmId the alarm
     * @param firedAt when it was due
     * @return the plan, or empty if there is no such alarm or nothing is set up
     */
    Optional<WakePlan> wake(long alarmId, Instant firedAt);
}
