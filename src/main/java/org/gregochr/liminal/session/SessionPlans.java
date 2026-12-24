package org.gregochr.liminal.session;

import java.time.Instant;
import java.util.Optional;

/** Looks up the input for a session that is taken up again, from what liminal has saved. */
public interface SessionPlans {

    /** The user's sleep settings, or empty if there is no such user or nothing is set up. */
    Optional<SleepPlan> sleep(long userId);

    /** The alarm's settings for a firing, or empty if there is no such alarm or nothing is set up. */
    Optional<WakePlan> wake(long alarmId, Instant firedAt);
}
