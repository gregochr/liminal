package org.gregochr.liminal.service.engine;

import java.time.Instant;

/**
 * What the engine tells of one session.
 *
 * @param alarmId the alarm for a wake, null for a sleep
 * @param startedAt when it started, or for a wake when its alarm was due; the newest of two is the later
 * @param phase how far it has got
 * @param volume the room's volume, or null while not known
 * @param targetVolume what a wake was started with, or null for a sleep
 * @param startAt when the fade started, or null
 * @param endAt when the fade ends, or null
 */
public record EngineSession(Long alarmId, Instant startedAt, SessionPhase phase, Integer volume, Integer targetVolume,
        Instant startAt, Instant endAt) {
}
