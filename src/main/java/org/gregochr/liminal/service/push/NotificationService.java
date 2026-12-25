package org.gregochr.liminal.service.push;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.gregochr.liminal.model.PushSubscription;
import org.gregochr.liminal.repository.PushSubscriptionRepository;
import org.gregochr.liminal.repository.UserRepository;
import org.gregochr.liminal.service.FieldsException;
import org.gregochr.liminal.service.UserNews;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/**
 * Keeps the devices to be told things, and tells them by push. The push service's answer decides: 2xx is delivered,
 * 404 or 410 means the subscription is gone and it is deleted, and anything else is logged and is not a delivery. An
 * endpoint is a secret address: it is never logged.
 */
@Service
@Slf4j
public class NotificationService {

    private static final int LONGEST_ENDPOINT = 1024;
    private static final int LONGEST_KEY = 255;

    private final PushSubscriptionRepository subscriptions;
    private final UserRepository users;
    private final PushSender sender;
    private final ObjectMapper json;
    private final Executor executor;
    private final PushAddresses addresses;
    private final UserNews news;
    private final KnownDevices devices;

    /** Makes it. */
    public NotificationService(PushSubscriptionRepository subscriptions, UserRepository users, PushSender sender,
            ObjectMapper json, Executor backgroundExecutor, PushAddresses addresses, UserNews news,
            KnownDevices devices) {
        this.subscriptions = subscriptions;
        this.users = users;
        this.sender = sender;
        this.json = json;
        this.executor = backgroundExecutor;
        this.addresses = addresses;
        this.news = news;
        this.devices = devices;
    }

    /** The server's public key, or null when alerts are not set up. */
    public String publicKey() {
        return sender.publicKey();
    }

    /** Whether an alert for this user would have anywhere to go. */
    public boolean canAlert(long userId) {
        return sender.publicKey() != null && subscriptions.existsByUserId(userId);
    }

    /**
     * Keeps a device's subscription. A device belongs to whoever last turned alerts on there, so the same endpoint is
     * taken from anybody else.
     */
    public synchronized void subscribe(long userId, SubscriptionRequest request) {
        check(request);
        List<PushSubscription> known = subscriptions.findByEndpoint(request.endpoint());
        known.stream().filter(other -> other.getUser().getId() != userId).forEach(subscriptions::delete);
        PushSubscription subscription = known.stream().filter(mine -> mine.getUser().getId() == userId)
            .findFirst()
            .orElseGet(() -> PushSubscription.builder().user(users.getReferenceById(userId))
                .endpoint(request.endpoint()).build());
        subscription.setP256dh(request.keys().p256dh());
        subscription.setAuth(request.keys().auth());
        devices.keep(userId, subscriptions.save(subscription));
        news.changed(userId);
        log.info("Push subscription kept — userId={}", userId);
    }

    private void check(SubscriptionRequest request) {
        if (request.endpoint() == null || request.endpoint().length() > LONGEST_ENDPOINT
                || !addresses.allowed(request.endpoint())) {
            throw new FieldsException(Map.of("endpoint", "This is not an address alerts can be sent to."));
        }
        SubscriptionRequest.Keys keys = request.keys();
        if (keys == null || !usable(keys.p256dh()) || !usable(keys.auth())) {
            throw new FieldsException(Map.of("keys", "The browser's keys are missing."));
        }
    }

    private static boolean usable(String key) {
        return key != null && !key.isBlank() && key.length() <= LONGEST_KEY;
    }

    /** Forgets this user's subscription for an endpoint, if there is one. */
    public void unsubscribe(long userId, String endpoint) {
        // Out of memory first: one signed out while the database is down is not told anything either.
        if (devices.holds(userId, endpoint)) {
            devices.forget(endpoint);
        }
        subscriptions.findByEndpoint(endpoint).stream().filter(mine -> mine.getUser().getId() == userId)
            .forEach(mine -> {
                subscriptions.delete(mine);
                // And again: a read made between the two would have kept it once more.
                devices.forget(endpoint);
            });
        news.changed(userId);
    }

    /** Sends an alert without keeping the caller waiting. */
    public void alert(long userId, String title, String body) {
        executor.execute(() -> {
            try {
                deliver(userId, title, body);
            } catch (RuntimeException e) {
                log.error("An alert could not be sent — userId={}, title={}: {}", userId, title,
                    e.getClass().getSimpleName());
            }
        });
    }

    /**
     * Sends a message to every device of a user and waits for the answers.
     *
     * @return how many it was delivered to
     */
    public int deliver(long userId, String title, String body) {
        if (sender.publicKey() == null) {
            log.warn("Alerts are not set up, so nobody was told — userId={}, title={}", userId, title);
            return 0;
        }
        byte[] payload = payload(title, body);
        List<CompletableFuture<Boolean>> sent = devices.of(userId).stream()
            .map(device -> CompletableFuture.supplyAsync(() -> push(userId, device, payload), executor))
            .toList();
        int delivered = (int) sent.stream().filter(CompletableFuture::join).count();
        if (delivered == 0) {
            log.warn("An alert reached no device — userId={}, title={}", userId, title);
        }
        return delivered;
    }

    private void gone(long userId, PushSubscription device) {
        devices.forget(device.getEndpoint());
        try {
            subscriptions.delete(device);
            devices.forget(device.getEndpoint());
            news.changed(userId);
        } catch (RuntimeException e) {
            log.warn("A subscription that is gone could not be deleted — userId={}: {}", userId,
                e.getClass().getSimpleName());
        }
    }

    private byte[] payload(String title, String body) {
        try {
            return json.writeValueAsString(Map.of("title", title, "body", body)).getBytes(StandardCharsets.UTF_8);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Two strings could not be written as JSON", e);
        }
    }

    private boolean push(long userId, PushSubscription device, byte[] payload) {
        if (!addresses.allowed(device.getEndpoint())) {
            log.warn("A subscription is not at a push service liminal sends to — userId={}", userId);
            return false;
        }
        try {
            int status = sender.send(device.getEndpoint(), device.getP256dh(), device.getAuth(), payload);
            if (status >= 200 && status < 300) {
                return true;
            }
            if (status == 404 || status == 410) {
                log.info("A push subscription is gone and is deleted — userId={}, status={}", userId, status);
                gone(userId, device);
            } else {
                log.warn("A push was not accepted — userId={}, status={}", userId, status);
            }
        } catch (PushException e) {
            log.warn("A push got no answer — userId={}: {}", userId, e.getMessage());
        }
        return false;
    }
}
