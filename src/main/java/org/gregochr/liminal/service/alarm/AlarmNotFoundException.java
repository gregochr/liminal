package org.gregochr.liminal.service.alarm;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * An alarm does not exist, or does not belong to the caller.
 *
 * <p>Deliberately one exception for both cases, mapping to 404. Distinguishing them — 404 for
 * absent, 403 for someone else's — would confirm which ids exist, turning the id space into
 * an enumeration oracle. The caller has no legitimate way to tell the difference apart, so
 * neither should the response.
 */
@ResponseStatus(HttpStatus.NOT_FOUND)
public class AlarmNotFoundException extends RuntimeException {

    /** Creates the exception for the given alarm id. */
    public AlarmNotFoundException(Long alarmId) {
        super("Alarm not found: " + alarmId);
    }
}
