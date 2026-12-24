package org.gregochr.liminal.repository;

import org.gregochr.liminal.model.SavedSession;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.List;

/** Stores sleeps and wakes. */
public interface SavedSessionRepository extends JpaRepository<SavedSession, String> {

    /** Finds the sessions not yet over, and those over since then, the oldest first. */
    @Query("select s from SavedSession s where s.endedAt is null or s.endedAt > :since order by s.startedAt")
    List<SavedSession> findOpenOrEndedSince(Instant since);
}
