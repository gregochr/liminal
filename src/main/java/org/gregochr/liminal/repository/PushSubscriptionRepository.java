package org.gregochr.liminal.repository;

import org.gregochr.liminal.model.PushSubscription;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/** Stores browser push subscriptions. */
public interface PushSubscriptionRepository extends JpaRepository<PushSubscription, Long> {

    /** Finds every push subscription a user has registered. */
    List<PushSubscription> findByUserId(Long userId);

    /** Finds every registration of one push endpoint, whoever it belongs to. */
    List<PushSubscription> findByEndpoint(String endpoint);

    /** Tells whether a user has any subscription. */
    boolean existsByUserId(Long userId);
}
