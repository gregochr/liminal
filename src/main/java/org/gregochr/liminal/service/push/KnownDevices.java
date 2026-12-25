package org.gregochr.liminal.service.push;

import lombok.extern.slf4j.Slf4j;
import org.gregochr.liminal.model.PushSubscription;
import org.gregochr.liminal.repository.PushSubscriptionRepository;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Each user's devices, with the last list read kept in memory for when the database cannot be read: that is when
 * there is most to tell. What is kept holds secret addresses and keys and is never logged.
 */
@Component
@Slf4j
public class KnownDevices {

    private final PushSubscriptionRepository subscriptions;
    private final Map<Long, List<PushSubscription>> last = new HashMap<>();
    /** How often what is kept has been changed: a list read before a change is not put back over it. */
    private long changes;

    KnownDevices(PushSubscriptionRepository subscriptions) {
        this.subscriptions = subscriptions;
    }

    /** Reads everybody's devices, at start-up. A failure leaves them to be read as they are first needed. */
    @EventListener(ApplicationReadyEvent.class)
    public void load() {
        long before = version();
        try {
            Map<Long, List<PushSubscription>> all = subscriptions.findAll().stream()
                .collect(Collectors.groupingBy(device -> device.getUser().getId()));
            synchronized (this) {
                if (changes == before) {
                    last.putAll(all);
                }
            }
        } catch (RuntimeException e) {
            log.warn("The devices to alert could not be read: {}", e.getClass().getSimpleName());
        }
    }

    /** The user's devices: as the database has them, or as it last did if it cannot be read. */
    List<PushSubscription> of(long userId) {
        long before = version();
        try {
            List<PushSubscription> read = subscriptions.findByUserId(userId);
            synchronized (this) {
                if (changes == before) {
                    last.put(userId, List.copyOf(read));
                }
            }
            return read;
        } catch (RuntimeException e) {
            log.warn("A user's devices could not be read; the last known are used — userId={}: {}", userId,
                e.getClass().getSimpleName());
            synchronized (this) {
                return last.getOrDefault(userId, List.of());
            }
        }
    }

    /** A device now belongs to this user, and to nobody else. */
    synchronized void keep(long userId, PushSubscription device) {
        forget(device.getEndpoint());
        List<PushSubscription> mine = new ArrayList<>(last.getOrDefault(userId, List.of()));
        mine.add(device);
        last.put(userId, List.copyOf(mine));
    }

    /** Whether what is kept has this device as this user's. */
    synchronized boolean holds(long userId, String endpoint) {
        return last.getOrDefault(userId, List.of()).stream()
            .anyMatch(device -> device.getEndpoint().equals(endpoint));
    }

    /** A device is gone, or has been signed out. */
    synchronized void forget(String endpoint) {
        changes++;
        last.replaceAll((user, devices) -> devices.stream()
            .filter(device -> !device.getEndpoint().equals(endpoint)).toList());
    }

    private synchronized long version() {
        return changes;
    }
}
