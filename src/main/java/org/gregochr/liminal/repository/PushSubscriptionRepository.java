package org.gregochr.liminal.repository;

import org.gregochr.liminal.model.PushSubscription;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/** Stores browser push subscriptions. */
public interface PushSubscriptionRepository extends JpaRepository<PushSubscription, Long> {

    /** Finds every push subscription a user has registered. */
    List<PushSubscription> findByUserId(Long userId);

    /** Tells whether a user has already registered this push endpoint. */
    boolean existsByUserIdAndEndpoint(Long userId, String endpoint);
}
