package org.gregochr.liminal.repository;

import org.gregochr.liminal.model.PlaybackConfig;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

/** Stores users' playback settings. */
public interface PlaybackConfigRepository extends JpaRepository<PlaybackConfig, Long> {

    /** Finds a user's playback settings, if they have any. */
    Optional<PlaybackConfig> findByUserId(Long userId);
}
