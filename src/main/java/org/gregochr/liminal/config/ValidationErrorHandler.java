package org.gregochr.liminal.config;

import lombok.extern.slf4j.Slf4j;
import org.gregochr.liminal.service.ConflictException;
import org.gregochr.liminal.service.FieldsException;
import org.gregochr.liminal.service.UnavailableException;
import org.gregochr.liminal.service.alarm.AlarmNotFoundException;
import org.gregochr.liminal.service.alarm.ScheduleException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Turns every refusal into {@code {"error": "<sentence for a person>"}}, with {@code fields} for a bad field.
 *
 * <p>Field names and sentences only. Deliberately not the rejected value: these bodies reach logs and consoles, and
 * echoing input back is how a validation error turns into a reflection gadget.
 *
 * <p>Ahead of {@link SseAsyncErrorHandler}: a body that cannot be read has an {@code IOException} as its cause, which
 * that handler would otherwise take.
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
@Slf4j
public class ValidationErrorHandler {

    private static final String ERROR = "error";

    private static ResponseEntity<Map<String, Object>> answer(HttpStatus status, String error) {
        return ResponseEntity.status(status).body(Map.of(ERROR, error));
    }

    private static ResponseEntity<Map<String, Object>> fields(String error, Map<String, String> fields) {
        log.warn("Request rejected by validation — fields={}", fields.keySet());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Map.of(ERROR, error, "fields", fields));
    }

    /** Turns a bean-validation failure into a 400 response listing the invalid fields. */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, Object>> onValidationFailure(MethodArgumentNotValidException e) {
        Map<String, String> fields = new LinkedHashMap<>();
        e.getBindingResult().getFieldErrors()
                .forEach(err -> fields.putIfAbsent(err.getField(), err.getDefaultMessage()));
        return fields("Validation failed", fields);
    }

    /** A request refused because of particular fields. */
    @ExceptionHandler(FieldsException.class)
    public ResponseEntity<Map<String, Object>> onFields(FieldsException e) {
        return fields(e.getMessage(), e.fields());
    }

    /** A body that is not what was asked for. */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, Object>> onUnreadable(HttpMessageNotReadableException e) {
        return answer(HttpStatus.BAD_REQUEST, "That request could not be read.");
    }

    /** Something that cannot be done as things stand. */
    @ExceptionHandler(ConflictException.class)
    public ResponseEntity<Map<String, Object>> onConflict(ConflictException e) {
        return answer(HttpStatus.CONFLICT, e.getMessage());
    }

    /** Something needed that could not be reached. */
    @ExceptionHandler(UnavailableException.class)
    public ResponseEntity<Map<String, Object>> onUnavailable(UnavailableException e) {
        return answer(HttpStatus.SERVICE_UNAVAILABLE, e.getMessage());
    }

    /** An alarm that is not there, or is somebody else's. */
    @ExceptionHandler(AlarmNotFoundException.class)
    public ResponseEntity<Map<String, Object>> onNoAlarm(AlarmNotFoundException e) {
        return answer(HttpStatus.NOT_FOUND, "There is no such alarm.");
    }

    /** The database or the schedule failing. */
    @ExceptionHandler({DataAccessException.class, TransactionException.class, ScheduleException.class})
    public ResponseEntity<Map<String, Object>> onStoreFailure(RuntimeException e) {
        log.error("The database or the schedule could not be used", e);
        return answer(HttpStatus.SERVICE_UNAVAILABLE, "liminal could not reach its database. Try again.");
    }
}
