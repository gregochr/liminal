package org.gregochr.liminal.session;

import org.gregochr.liminal.model.WakeRun;

import java.time.Instant;
import java.util.List;

/** Where firings are kept. */
public interface WakeRunStore {

    /**
     * Saves a firing as starting, and in the same transaction disables a one-off alarm.
     *
     * @return false if this firing is already saved, so it is not to be started again
     */
    boolean begin(long alarmId, long userId, Instant firedAt, Instant deadline);

    /** Moves a starting run on; a run that is no longer starting is left as it is. */
    void finish(long alarmId, Instant firedAt, WakeRun.Phase phase);

    /** Marks every starting run of an alarm stopped. */
    void stop(long alarmId);

    /** The runs still starting, the oldest firing first. */
    List<WakeRun> unfinished();
}
