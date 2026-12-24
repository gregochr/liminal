package org.gregochr.liminal.config;

import org.gregochr.liminal.service.LogSafe;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;

import java.io.IOException;

/**
 * Suppresses noisy "Broken pipe" IOException errors that occur when SSE clients
 * disconnect (browser navigates away, phone sleeps). These are harmless — the
 * emitter's onError callback handles cleanup — but Tomcat logs them at ERROR
 * level, polluting production logs.
 */
@ControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
@Slf4j
public class SseAsyncErrorHandler {

    /**
     * Swallows a broken pipe on the event stream, which only means the client went away, and rethrows any other I/O
     * failure.
     */
    @ExceptionHandler(IOException.class)
    public ResponseEntity<Void> handleBrokenPipe(IOException ex, HttpServletRequest request) {
        String message = ex.getMessage();
        if (message != null && message.contains("Broken pipe")) {
            log.debug("SSE client disconnected (broken pipe) — {}", LogSafe.value(request.getRequestURI()));
            return null; // response already committed, nothing to send
        }
        // Re-throw non-broken-pipe IOExceptions
        throw new RuntimeException(ex);
    }
}
