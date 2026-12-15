package org.gregochr.liminal.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import nl.martijndwars.webpush.Notification;
import nl.martijndwars.webpush.PushService;
import org.gregochr.liminal.properties.VapidProperties;
import org.gregochr.liminal.model.PushSubscription;
import org.gregochr.liminal.model.User;
import org.gregochr.liminal.repository.PushSubscriptionRepository;
import org.gregochr.liminal.repository.UserRepository;
import org.springframework.stereotype.Service;

import jakarta.annotation.PostConstruct;
import java.security.GeneralSecurityException;
import java.util.List;
import java.util.Map;

@Service
@Slf4j
public class NotificationService {

    private final PushSubscriptionRepository subscriptionRepository;
    private final UserRepository userRepository;
    private final VapidProperties vapidProperties;
    private final ObjectMapper objectMapper;

    private PushService pushService;

    public NotificationService(PushSubscriptionRepository subscriptionRepository,
                               UserRepository userRepository,
                               VapidProperties vapidProperties,
                               ObjectMapper objectMapper) {
        this.subscriptionRepository = subscriptionRepository;
        this.userRepository = userRepository;
        this.vapidProperties = vapidProperties;
        this.objectMapper = objectMapper;
    }

    @PostConstruct
    void init() {
        try {
            if (vapidProperties.getPublicKey() != null && vapidProperties.getPrivateKey() != null
                    && !vapidProperties.getPublicKey().isBlank()) {
                pushService = new PushService();
                pushService.setPublicKey(vapidProperties.getPublicKey());
                pushService.setPrivateKey(vapidProperties.getPrivateKey());
                pushService.setSubject("mailto:noreply@liminal.chrisjgregory.dev");
                log.info("Web Push service initialized with VAPID keys");
            } else {
                // ERROR, not WARN. Push is the only way a failed alarm reaches the user —
                // nobody reads a log at 07:00. Running without VAPID keys means the safety
                // net is off and every wake failure is silent, so this deserves to look like
                // the problem it is on startup.
                log.error("VAPID keys not configured — push notifications DISABLED. "
                        + "Wake and sleep failures will not reach the user. "
                        + "Set VAPID_PUBLIC_KEY and VAPID_PRIVATE_KEY.");
            }
        } catch (GeneralSecurityException e) {
            log.error("Failed to initialize Web Push service: {}", e.getMessage());
        }
    }

    public PushSubscription subscribe(Long userId, String endpoint, String p256dh, String auth) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("User not found: " + userId));

        if (subscriptionRepository.existsByUserIdAndEndpoint(userId, endpoint)) {
            log.debug("Subscription already exists for user {} at endpoint", userId);
            return subscriptionRepository.findByUserId(userId).stream()
                    .filter(s -> s.getEndpoint().equals(endpoint))
                    .findFirst()
                    .orElseThrow();
        }

        PushSubscription subscription = PushSubscription.builder()
                .user(user)
                .endpoint(endpoint)
                .p256dh(p256dh)
                .auth(auth)
                .build();

        PushSubscription saved = subscriptionRepository.save(subscription);
        log.info("Push subscription registered for user {}", userId);
        return saved;
    }

    public void sendToUser(Long userId, String title, String body) {
        if (pushService == null) {
            log.warn("Push service not initialized — skipping notification for user {}", userId);
            return;
        }

        List<PushSubscription> subscriptions = subscriptionRepository.findByUserId(userId);
        if (subscriptions.isEmpty()) {
            log.warn("No push subscriptions for user {} — cannot send notification", userId);
            return;
        }

        String payload;
        try {
            payload = objectMapper.writeValueAsString(Map.of("title", title, "body", body));
        } catch (Exception e) {
            log.error("Failed to serialize push payload: {}", e.getMessage());
            return;
        }

        for (PushSubscription sub : subscriptions) {
            try {
                Notification notification = new Notification(
                        sub.getEndpoint(),
                        sub.getP256dh(),
                        sub.getAuth(),
                        payload.getBytes()
                );
                pushService.send(notification);
                log.debug("Push notification sent to user {} endpoint {}", userId, sub.getEndpoint());
            } catch (Exception e) {
                log.error("Failed to send push notification to user {}: {}", userId, e.getMessage());
            }
        }
    }

    public void notifyAlarmFailure(Long userId, Long alarmId, String reason) {
        sendToUser(userId, "Alarm Failed",
                "Alarm " + alarmId + " failed to start: " + reason);
    }

    public void notifyPlaybackStopped(Long userId, Long alarmId) {
        sendToUser(userId, "Playback Stopped",
                "Playback stopped unexpectedly during alarm " + alarmId);
    }

    public void notifyTokenRefreshFailed(Long userId, String service) {
        sendToUser(userId, "Token Refresh Failed",
                service + " token refresh failed — reconnect in Settings");
    }
}
