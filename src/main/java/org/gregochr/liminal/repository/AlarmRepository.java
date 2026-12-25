package org.gregochr.liminal.repository;

import java.time.LocalDate;
import java.time.LocalTime;
import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.model.AlarmType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Stores alarms. */
public interface AlarmRepository extends JpaRepository<Alarm, Long> {

    /** Finds every alarm a user owns. */
    List<Alarm> findByUserId(Long userId);

    /**
     * An alarm, but only if it belongs to this user.
     *
     * <p>Ownership is enforced in the query rather than by a check the caller must remember.
     * Every id-based alarm operation previously used {@code findById}, so any account could
     * disable, delete, retime or stop any other account's alarms by walking the id space —
     * and the one helper that did resolve the principal was called by a single read endpoint.
     * A lookup that cannot return someone else's row removes the chance to forget.
     */
    Optional<Alarm> findByIdAndUserId(Long id, Long userId);

    /** Finds a user's enabled alarms. */
    List<Alarm> findByUserIdAndEnabledTrue(Long userId);

    /**
     * Every enabled alarm across all users, with {@code days} eagerly fetched — used by
     * {@code the schedule check} on startup.
     *
     * <p>The fetch join is load-bearing, not an optimisation. {@code Alarm.days} is a lazy
     * {@code @ElementCollection} and {@code open-in-view} is false, so a plain
     * {@code findByEnabledTrue()} throws {@code LazyInitializationException} the moment
     * the scheduler reads it — which would make startup reconciliation fail for
     * every recurring alarm, silently, exactly as if it had never run. Caught by
     * {@code AlarmPersistenceIT} on its first execution.
     */
    @Query("select distinct a from Alarm a left join fetch a.days where a.enabled = true")
    List<Alarm> findEnabledWithDays();

    /**
     * Disables an alarm of one type by that one column, so that an edit made meanwhile is not written over.
     *
     * @param id the alarm
     * @param type only if it is of this type
     * @param day the date the firing was due, in the configured zone
     * @param time the time it was due: one set for later than that is left to ring then
     * @return how many were changed
     */
    @Modifying
    @Query("update Alarm a set a.enabled = false where a.id = :id and a.alarmType = :type "
        + "and (a.date is null or a.date < :day or (a.date = :day and a.wakeTime <= :time))")
    int disableIfOfType(Long id, AlarmType type, LocalDate day, LocalTime time);

    /**
     * Records that its owner stopped an alarm.
     *
     * @return how many were changed: none if it is not theirs
     */
    @Modifying
    @Query("update Alarm a set a.stoppedAt = :at where a.id = :id and a.user.id = :userId")
    int markStopped(Long id, Long userId, Instant at);
}
