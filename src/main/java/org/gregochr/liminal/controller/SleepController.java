package org.gregochr.liminal.controller;

import org.gregochr.liminal.service.SleepService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/sleep")
public class SleepController {

    private final SleepService sleepService;

    public SleepController(SleepService sleepService) {
        this.sleepService = sleepService;
    }

    @PostMapping("/start")
    public ResponseEntity<?> startSleep() {
        Long userId = resolveCurrentUserId();
        try {
            sleepService.startSleep(userId);
            return ResponseEntity.ok(Map.of("status", "started"));
        } catch (IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", e.getMessage()));
        }
    }

    @PostMapping("/stop")
    public ResponseEntity<Void> stopSleep() {
        Long userId = resolveCurrentUserId();
        sleepService.stopSleep(userId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/active")
    public ResponseEntity<?> isActive() {
        Long userId = resolveCurrentUserId();
        boolean active = sleepService.isActive(userId);
        if (active) {
            return ResponseEntity.ok(Map.of("active", true));
        }
        return ResponseEntity.noContent().build();
    }

    Long resolveCurrentUserId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof Long userId) {
            return userId;
        }
        throw new IllegalStateException("No authenticated user");
    }
}
