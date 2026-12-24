package org.gregochr.liminal.service.alarm;

import java.time.Instant;

/**
 * A snooze waiting to ring.
 *
 * @param alarmId the alarm
 * @param restartAt when it rings again
 */
public record PendingSnooze(long alarmId, Instant restartAt) {
}
