package org.gregochr.liminal.controller;

import org.gregochr.liminal.service.StopAnswers;
import org.gregochr.liminal.service.sleep.SleepService;
import org.gregochr.liminal.session.StopOutcome;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** Starts and stops the signed-in user's sleep; what it is doing comes from the event stream. */
@RestController
@RequestMapping("/api/sleep")
public class SleepController {

    private final SleepService sleep;
    private final StopAnswers answers;

    /** Creates the controller. */
    public SleepController(SleepService sleep, StopAnswers answers) {
        this.sleep = sleep;
        this.answers = answers;
    }

    /** Starts a sleep. */
    @PostMapping("/start")
    public ResponseEntity<Void> start(@AuthenticationPrincipal Long userId) {
        sleep.start(userId);
        return ResponseEntity.accepted().build();
    }

    /** Stops the sleep and says what it came to. */
    @PostMapping("/stop")
    public Map<String, StopOutcome> stop(@AuthenticationPrincipal Long userId) {
        return Map.of("outcome", answers.of(sleep.stop(userId)));
    }
}
