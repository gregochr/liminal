package org.gregochr.liminal.repository;

import org.gregochr.liminal.model.PlaybackConfig;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface PlaybackConfigRepository extends JpaRepository<PlaybackConfig, Long> {

    Optional<PlaybackConfig> findByUserId(Long userId);
}
