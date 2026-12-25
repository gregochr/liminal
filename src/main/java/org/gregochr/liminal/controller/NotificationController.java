package org.gregochr.liminal.controller;

import org.gregochr.liminal.service.FieldsException;
import org.gregochr.liminal.service.push.NotificationService;
import org.gregochr.liminal.service.push.SubscriptionRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** Push alerts for the signed-in user's devices. */
@RestController
@RequestMapping("/api/notifications")
public class NotificationController {

    private final NotificationService notifications;

    /** Creates the controller. */
    public NotificationController(NotificationService notifications) {
        this.notifications = notifications;
    }

    /** The public key a browser subscribes with. */
    public record Key(String key) {
    }

    /** The server's public key, null when alerts are not set up. */
    @GetMapping("/key")
    public Key key() {
        return new Key(notifications.publicKey());
    }

    /** Keeps a device's subscription. */
    @PostMapping("/subscribe")
    public ResponseEntity<Void> subscribe(@AuthenticationPrincipal Long userId,
            @RequestBody SubscriptionRequest request) {
        notifications.subscribe(userId, request);
        return ResponseEntity.status(HttpStatus.CREATED).build();
    }

    /** Forgets a device's subscription. */
    @DeleteMapping("/subscribe")
    public ResponseEntity<Void> unsubscribe(@AuthenticationPrincipal Long userId,
            @RequestBody Map<String, String> body) {
        String endpoint = body.get("endpoint");
        if (endpoint == null) {
            throw new FieldsException(Map.of("endpoint", "This is missing."));
        }
        notifications.unsubscribe(userId, endpoint);
        return ResponseEntity.noContent().build();
    }

    /** Sends a test alert and says how many devices took it. */
    @PostMapping("/test")
    public Map<String, Integer> test(@AuthenticationPrincipal Long userId) {
        return Map.of("devices",
            notifications.deliver(userId, "Test alert", "This is what an alarm that failed would look like."));
    }
}
