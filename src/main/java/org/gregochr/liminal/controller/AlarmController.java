package org.gregochr.liminal.controller;

import lombok.extern.slf4j.Slf4j;
import jakarta.validation.Valid;
import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.service.AlarmService;
import org.quartz.SchedulerException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/alarms")
@Slf4j
public class AlarmController {

    private final AlarmService alarmService;

    public AlarmController(AlarmService alarmService) {
        this.alarmService = alarmService;
    }

    @GetMapping
    public List<Alarm> getAlarms() {
        Long userId = resolveCurrentUserId();
        return alarmService.getAlarmsForUser(userId);
    }

    @PostMapping
    public ResponseEntity<Alarm> createAlarm(@Valid @RequestBody Alarm alarm) throws SchedulerException {
        Alarm created = alarmService.createAlarm(alarm, resolveCurrentUserId());
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @PutMapping("/{id}")
    public Alarm updateAlarm(@PathVariable Long id, @Valid @RequestBody Alarm alarm) throws SchedulerException {
        return alarmService.updateAlarm(id, resolveCurrentUserId(), alarm);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteAlarm(@PathVariable Long id) throws SchedulerException {
        alarmService.deleteAlarm(id, resolveCurrentUserId());
        return ResponseEntity.noContent().build();
    }

    @PatchMapping("/{id}/enabled")
    public Alarm setEnabled(@PathVariable Long id, @RequestBody Map<String, Boolean> body) throws SchedulerException {
        boolean enabled = body.getOrDefault("enabled", true);
        return alarmService.setEnabled(id, resolveCurrentUserId(), enabled);
    }

    @GetMapping("/active")
    public ResponseEntity<Map<String, Long>> getActiveAlarm() {
        return alarmService.getActiveAlarmId(resolveCurrentUserId())
                .map(id -> ResponseEntity.ok(Map.of("alarmId", id)))
                .orElse(ResponseEntity.noContent().build());
    }

    @PostMapping("/{id}/snooze")
    public ResponseEntity<?> snooze(@PathVariable Long id) throws SchedulerException {
        try {
            Instant restartTime = alarmService.snooze(id, resolveCurrentUserId());
            return ResponseEntity.ok(Map.of("restartTime", restartTime.toString()));
        } catch (IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", e.getMessage()));
        }
    }

    @DeleteMapping("/{id}/snooze")
    public ResponseEntity<Void> cancelSnooze(@PathVariable Long id) throws SchedulerException {
        alarmService.cancelSnooze(id, resolveCurrentUserId());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/stop")
    public ResponseEntity<Void> stopAlarm(@PathVariable Long id) throws SchedulerException {
        alarmService.stop(id, resolveCurrentUserId());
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
