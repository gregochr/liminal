package org.gregochr.liminal.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Turns bean-validation failures into a 400 that says what was wrong.
 *
 * <p>Without this a constraint violation surfaces as a 500, which is the wrong status and
 * tells the caller nothing. That matters more than usual here: every frontend screen funnels
 * errors into {@code console.error}, so a rejected save is invisible to the user — a response
 * body naming the offending field is the only thing that makes the failure diagnosable at all
 * until the UI grows an error surface.
 *
 * <p>Field names and the constraint message only. Deliberately not the rejected value: these
 * bodies reach logs and consoles, and echoing input back is how a validation error turns into
 * a reflection gadget.
 */
@RestControllerAdvice
@Slf4j
public class ValidationErrorHandler {

    /** Turns a bean-validation failure into a 400 response listing the invalid fields. */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, Object>> onValidationFailure(MethodArgumentNotValidException e) {
        Map<String, String> fields = new LinkedHashMap<>();
        e.getBindingResult().getFieldErrors()
                .forEach(err -> fields.putIfAbsent(err.getField(), err.getDefaultMessage()));

        log.warn("Request rejected by validation — fields={}", fields.keySet());

        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(Map.of("error", "Validation failed", "fields", fields));
    }
}
