package org.gregochr.liminal.repository;

import org.gregochr.liminal.model.Alarm;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface AlarmRepository extends JpaRepository<Alarm, Long> {

    List<Alarm> findByUserId(Long userId);

    List<Alarm> findByUserIdAndEnabledTrue(Long userId);
}
