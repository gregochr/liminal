package org.gregochr.liminal.controller;

import jakarta.servlet.http.HttpServletResponse;
import org.gregochr.liminal.service.SseTicketService;
import org.gregochr.liminal.service.live.EmitterSink;
import org.gregochr.liminal.service.live.LiveEvents;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.Map;

/** The event stream that carries the whole picture to the signed-in user's browser. */
@RestController
public class EventsController {

    private final LiveEvents live;
    private final SseTicketService tickets;

    /** Creates the controller. */
    public EventsController(LiveEvents live, SseTicketService tickets) {
        this.live = live;
        this.tickets = tickets;
    }

    /**
     * Issues a short-lived ticket for opening the event stream, which {@code EventSource} needs because it cannot set
     * headers.
     */
    @PostMapping(path = "/api/events/ticket")
    public Map<String, Object> ticket(@AuthenticationPrincipal Long userId) {
        return Map.of("ticket", tickets.issue(userId), "expiresInSeconds", SseTicketService.TTL_SECONDS);
    }

    /** Opens the stream; the picture is sent at once. */
    @GetMapping(path = "/api/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter events(@AuthenticationPrincipal Long userId, HttpServletResponse response) {
        response.setHeader("X-Accel-Buffering", "no");
        response.setHeader("Cache-Control", "no-cache");
        // No timeout: the heartbeat finds a browser that has gone.
        SseEmitter emitter = new SseEmitter(0L);
        Runnable ended = live.open(userId, new EmitterSink(emitter));
        emitter.onCompletion(ended);
        emitter.onTimeout(ended);
        emitter.onError(error -> ended.run());
        return emitter;
    }
}
