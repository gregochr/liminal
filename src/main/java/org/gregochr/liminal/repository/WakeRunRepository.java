package org.gregochr.liminal.repository;

import org.gregochr.liminal.model.WakeRun;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Stores the firings of alarms. */
public interface WakeRunRepository extends JpaRepository<WakeRun, Long> {

    /** Finds the run of one firing. */
    Optional<WakeRun> findByAlarmIdAndFiredAt(Long alarmId, Instant firedAt);

    /** Finds the runs in a phase, the oldest firing first. */
    List<WakeRun> findByPhaseOrderByFiredAt(WakeRun.Phase phase);

    /** Finds an alarm's runs in a phase. */
    List<WakeRun> findByAlarmIdAndPhase(Long alarmId, WakeRun.Phase phase);
}
