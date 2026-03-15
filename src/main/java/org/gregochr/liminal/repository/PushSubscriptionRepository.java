package org.gregochr.liminal.repository;

import org.gregochr.liminal.model.PushSubscription;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface PushSubscriptionRepository extends JpaRepository<PushSubscription, Long> {

    List<PushSubscription> findByUserId(Long userId);

    boolean existsByUserIdAndEndpoint(Long userId, String endpoint);
}
