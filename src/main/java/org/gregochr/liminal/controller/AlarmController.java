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
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** REST endpoints for the signed-in user's alarms: list, create, change, delete, enable, snooze and stop. */
@RestController
@RequestMapping("/api/alarms")
@Slf4j
public class AlarmController {

    private final AlarmService alarmService;

    /** Creates the controller with the alarm service. */
    public AlarmController(AlarmService alarmService) {
        this.alarmService = alarmService;
    }

    /** Lists the signed-in user's alarms. */
    @GetMapping
    public List<Alarm> getAlarms() {
        Long userId = resolveCurrentUserId();
        return alarmService.getAlarmsForUser(userId);
    }

    /** Creates an alarm for the signed-in user and schedules it. */
    @PostMapping
    public ResponseEntity<Alarm> createAlarm(@Valid @RequestBody Alarm alarm) throws SchedulerException {
        Alarm created = alarmService.createAlarm(alarm, resolveCurrentUserId());
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    /** Replaces the settings of one of the signed-in user's alarms and reschedules it. */
    @PutMapping("/{id}")
    public Alarm updateAlarm(@PathVariable Long id, @Valid @RequestBody Alarm alarm) throws SchedulerException {
        return alarmService.updateAlarm(id, resolveCurrentUserId(), alarm);
    }

    /** Deletes one of the signed-in user's alarms and unschedules it. */
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteAlarm(@PathVariable Long id) throws SchedulerException {
        alarmService.deleteAlarm(id, resolveCurrentUserId());
        return ResponseEntity.noContent().build();
    }

    /** Enables or disables one of the signed-in user's alarms. */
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

    /** Snoozes the ringing alarm and returns when it will ring again. */
    @PostMapping("/{id}/snooze")
    public ResponseEntity<?> snooze(@PathVariable Long id) throws SchedulerException {
        try {
            Instant restartTime = alarmService.snooze(id, resolveCurrentUserId());
            return ResponseEntity.ok(Map.of("restartTime", restartTime.toString()));
        } catch (IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", e.getMessage()));
        }
    }

    /** Cancels a pending snooze. */
    @DeleteMapping("/{id}/snooze")
    public ResponseEntity<Void> cancelSnooze(@PathVariable Long id) throws SchedulerException {
        alarmService.cancelSnooze(id, resolveCurrentUserId());
        return ResponseEntity.noContent().build();
    }

    /** Stops a ringing alarm. */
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
