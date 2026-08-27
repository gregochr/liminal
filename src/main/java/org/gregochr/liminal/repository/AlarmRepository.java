package org.gregochr.liminal.repository;

import org.gregochr.liminal.model.Alarm;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

public interface AlarmRepository extends JpaRepository<Alarm, Long> {

    List<Alarm> findByUserId(Long userId);

    List<Alarm> findByUserIdAndEnabledTrue(Long userId);

    /**
     * Every enabled alarm across all users, with {@code days} eagerly fetched — used by
     * {@code AlarmReconciler} on startup.
     *
     * <p>The fetch join is load-bearing, not an optimisation. {@code Alarm.days} is a lazy
     * {@code @ElementCollection} and {@code open-in-view} is false, so a plain
     * {@code findByEnabledTrue()} throws {@code LazyInitializationException} the moment
     * {@code buildCronTrigger} reads it — which would make startup reconciliation fail for
     * every recurring alarm, silently, exactly as if it had never run. Caught by
     * {@code AlarmPersistenceIT} on its first execution.
     */
    @Query("select distinct a from Alarm a left join fetch a.days where a.enabled = true")
    List<Alarm> findEnabledWithDays();
}
