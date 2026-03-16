package org.gregochr.liminal.controller;

import org.gregochr.liminal.service.SchedulerService;
import org.gregochr.liminal.service.SleepRampState;
import org.gregochr.liminal.service.SleepService;
import org.gregochr.liminal.service.SseEmitterService;
import org.gregochr.liminal.service.WakeRampState;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import jakarta.servlet.http.HttpServletResponse;
import java.util.HashMap;
import java.util.Map;

@RestController
public class SseController {

    private final SseEmitterService sseEmitterService;
    private final SleepService sleepService;
    private final SchedulerService schedulerService;

    public SseController(SseEmitterService sseEmitterService,
                         SleepService sleepService,
                         SchedulerService schedulerService) {
        this.sseEmitterService = sseEmitterService;
        this.sleepService = sleepService;
        this.schedulerService = schedulerService;
    }

    @GetMapping(path = "/api/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter events(HttpServletResponse response) {
        Long userId = resolveCurrentUserId();

        response.setHeader("X-Accel-Buffering", "no");
        response.setHeader("Cache-Control", "no-cache");

        SseEmitter emitter = sseEmitterService.createEmitter(userId);

        // Send initial state snapshot
        Map<String, Object> state = new HashMap<>();
        SleepRampState sleepState = sleepService.getSleepState(userId);
        state.put("sleep", sleepState);
        WakeRampState wakeState = schedulerService.getWakeState(userId);
        state.put("wake", wakeState);
        state.put("snooze", schedulerService.getSnoozeInfo(userId));

        sseEmitterService.sendToUser(userId, "state", state);

        return emitter;
    }

    private Long resolveCurrentUserId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return (Long) auth.getPrincipal();
    }
}
