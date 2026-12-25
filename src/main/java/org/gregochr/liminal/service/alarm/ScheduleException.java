package org.gregochr.liminal.service.alarm;

/** The schedule could not be read or changed. Unchecked, so that a transaction around it is rolled back. */
public class ScheduleException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** A failure caused by the scheduler. */
    public ScheduleException(Throwable cause) {
        super("The alarm schedule could not be used", cause);
    }
}
