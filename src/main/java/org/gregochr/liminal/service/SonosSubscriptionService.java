package org.gregochr.liminal.service;

import lombok.extern.slf4j.Slf4j;
import org.gregochr.liminal.config.SonosProperties;
import org.springframework.http.*;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Service
@Slf4j
public class SonosSubscriptionService {

    private static final String API_BASE = "https://api.ws.sonos.com/control/api/v1";

    private final SonosPlaybackService sonosPlaybackService;
    private final SonosProperties properties;

    // groupId:namespace -> subscription time
    private final Map<String, Instant> activeSubscriptions = new ConcurrentHashMap<>();
    // groupId -> refresh token (for renewals)
    private final Map<String, String> subscriptionRefreshTokens = new ConcurrentHashMap<>();

    public SonosSubscriptionService(SonosPlaybackService sonosPlaybackService,
                                     SonosProperties properties) {
        this.sonosPlaybackService = sonosPlaybackService;
        this.properties = properties;
    }

    private boolean isCallbackConfigured() {
        String url = properties.getCallbackBaseUrl();
        return url != null && !url.isBlank();
    }

    public boolean subscribe(String groupId, String namespace, String username, String refreshToken) {
        if (!isCallbackConfigured()) {
            log.debug("Sonos subscription skipped — callbackBaseUrl not configured, using periodic verification only");
            return false;
        }
        try {
            sonosPlaybackService.executeWithRetry(() -> {
                HttpHeaders headers = sonosPlaybackService.authHeaders(refreshToken);
                headers.setContentType(MediaType.APPLICATION_JSON);

                HttpEntity<Void> request = new HttpEntity<>(headers);
                sonosPlaybackService.getRestTemplate().postForEntity(
                        API_BASE + "/groups/{groupId}/{namespace}/subscription",
                        request, Void.class, groupId, namespace);
            });

            String key = groupId + ":" + namespace;
            activeSubscriptions.put(key, Instant.now());
            subscriptionRefreshTokens.put(groupId, refreshToken);
            log.info("Sonos subscription created — user={}, groupId={}, namespace={}", username, groupId, namespace);
            return true;
        } catch (Exception e) {
            log.warn("Sonos subscription failed — user={}, groupId={}, namespace={}: {}",
                    username, groupId, namespace, e.getMessage());
            return false;
        }
    }

    public void unsubscribe(String groupId, String namespace, String username, String refreshToken) {
        try {
            HttpHeaders headers = sonosPlaybackService.authHeaders(refreshToken);
            HttpEntity<Void> request = new HttpEntity<>(headers);

            sonosPlaybackService.getRestTemplate().exchange(
                    API_BASE + "/groups/{groupId}/{namespace}/subscription",
                    HttpMethod.DELETE, request, Void.class, groupId, namespace);

            String key = groupId + ":" + namespace;
            activeSubscriptions.remove(key);
            log.info("Sonos subscription removed — user={}, groupId={}, namespace={}", username, groupId, namespace);
        } catch (Exception e) {
            log.warn("Sonos unsubscribe failed — user={}, groupId={}, namespace={}: {}",
                    username, groupId, namespace, e.getMessage());
            activeSubscriptions.remove(groupId + ":" + namespace);
        }
    }

    public void subscribeAll(String groupId, String username, String refreshToken) {
        subscribe(groupId, "playback", username, refreshToken);
        subscribe(groupId, "groupVolume", username, refreshToken);
    }

    public void unsubscribeAll(String groupId, String username, String refreshToken) {
        unsubscribe(groupId, "playback", username, refreshToken);
        unsubscribe(groupId, "groupVolume", username, refreshToken);
    }

    @Scheduled(fixedRate = 2 * 24 * 60 * 60 * 1000) // every 2 days
    public void renewSubscriptions() {
        if (activeSubscriptions.isEmpty()) return;

        log.info("Renewing {} Sonos subscriptions", activeSubscriptions.size());

        for (String key : Set.copyOf(activeSubscriptions.keySet())) {
            String[] parts = key.split(":", 2);
            if (parts.length != 2) continue;

            String groupId = parts[0];
            String namespace = parts[1];

            String refreshToken = subscriptionRefreshTokens.get(groupId);
            if (refreshToken == null) {
                log.warn("Sonos subscription renewal skipped — no refresh token for groupId={}", groupId);
                activeSubscriptions.remove(key);
                continue;
            }

            try {
                sonosPlaybackService.executeWithRetry(() -> {
                    HttpHeaders headers = sonosPlaybackService.authHeaders(refreshToken);
                    headers.setContentType(MediaType.APPLICATION_JSON);

                    HttpEntity<Void> request = new HttpEntity<>(headers);
                    sonosPlaybackService.getRestTemplate().postForEntity(
                            API_BASE + "/groups/{groupId}/{namespace}/subscription",
                            request, Void.class, groupId, namespace);
                });

                activeSubscriptions.put(key, Instant.now());
                log.info("Sonos subscription renewed — groupId={}, namespace={}, nextRenewal=~2days", groupId, namespace);
            } catch (Exception e) {
                log.warn("Sonos subscription renewal failed — groupId={}, namespace={}: {}",
                        groupId, namespace, e.getMessage());
                activeSubscriptions.remove(key);
            }
        }
    }

    public boolean isSubscribed(String groupId, String namespace) {
        return activeSubscriptions.containsKey(groupId + ":" + namespace);
    }

    // Package-private for testing
    Map<String, Instant> getActiveSubscriptions() {
        return activeSubscriptions;
    }
}
