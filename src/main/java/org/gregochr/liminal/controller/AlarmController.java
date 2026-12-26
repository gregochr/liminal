package org.gregochr.liminal.controller;

import jakarta.validation.Valid;
import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.service.FieldsException;
import org.gregochr.liminal.service.StopAnswers;
import org.gregochr.liminal.service.alarm.AlarmService;
import org.gregochr.liminal.service.alarm.PendingSnooze;
import org.gregochr.liminal.session.StopOutcome;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** The signed-in user's alarms: list, create, change, delete, enable, snooze and stop. */
@RestController
@RequestMapping("/api/alarms")
public class AlarmController {

    private final AlarmService alarms;
    private final StopAnswers answers;

    /** Creates the controller. */
    public AlarmController(AlarmService alarms, StopAnswers answers) {
        this.alarms = alarms;
        this.answers = answers;
    }

    /** Lists the alarms. */
    @GetMapping
    public List<Alarm> list(@AuthenticationPrincipal Long userId) {
        return alarms.list(userId);
    }

    /** Creates an alarm and schedules it. */
    @PostMapping
    public ResponseEntity<Alarm> create(@AuthenticationPrincipal Long userId,
            @Valid @RequestBody AlarmRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(alarms.create(userId, request.toAlarm()));
    }

    /** Replaces an alarm's settings and reschedules it. */
    @PutMapping("/{id}")
    public Alarm update(@AuthenticationPrincipal Long userId, @PathVariable long id,
            @Valid @RequestBody AlarmRequest request) {
        return alarms.update(userId, id, request.toAlarm());
    }

    /** Deletes an alarm. */
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@AuthenticationPrincipal Long userId, @PathVariable long id) {
        alarms.delete(userId, id);
        return ResponseEntity.noContent().build();
    }

    /** Switches an alarm on or off. */
    @PatchMapping("/{id}/enabled")
    public Alarm setEnabled(@AuthenticationPrincipal Long userId, @PathVariable long id,
            @RequestBody Map<String, Boolean> body) {
        Boolean enabled = body.get("enabled");
        if (enabled == null) {
            throw new FieldsException(Map.of("enabled", "This is missing."));
        }
        return alarms.setEnabled(userId, id, enabled);
    }

    /** Snoozes the ringing alarm and says when it rings again. */
    @PostMapping("/{id}/snooze")
    public PendingSnooze snooze(@AuthenticationPrincipal Long userId, @PathVariable long id) {
        return alarms.snooze(userId, id);
    }

    /** Cancels a pending snooze. */
    @DeleteMapping("/{id}/snooze")
    public ResponseEntity<Void> cancelSnooze(@AuthenticationPrincipal Long userId, @PathVariable long id) {
        alarms.cancelSnooze(userId, id);
        return ResponseEntity.noContent().build();
    }

    /** Stops an alarm and says what it came to. */
    @PostMapping("/{id}/stop")
    public Map<String, StopOutcome> stop(@AuthenticationPrincipal Long userId, @PathVariable long id) {
        return Map.of("outcome", answers.of(alarms.stop(userId, id)));
    }
}
