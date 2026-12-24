package org.gregochr.liminal.session;

import java.time.Instant;

/**
 * A session's identity, which its ramp keys carry.
 *
 * @param kind sleep or wake
 * @param ownerId the user for a sleep, the alarm for a wake
 * @param startedAt when it started, or for a wake the firing time, in epoch seconds
 */
public record SessionId(SessionKind kind, long ownerId, long startedAt) {

    static SessionId sleep(long userId, Instant startedAt) {
        return new SessionId(SessionKind.SLEEP, userId, startedAt.getEpochSecond());
    }

    static SessionId wake(long alarmId, Instant firedAt) {
        return new SessionId(SessionKind.WAKE, alarmId, firedAt.getEpochSecond());
    }

    /** The name it is saved under. */
    String key() {
        return musicKey();
    }

    /** The key of the Sonos ramp. */
    String musicKey() {
        return key(kind == SessionKind.SLEEP ? "sleep" : "wake");
    }

    /** The key of the Hue ramps. */
    String lightsKey() {
        return key(kind == SessionKind.SLEEP ? "dusk" : "wake");
    }

    private String key(String prefix) {
        return prefix + "-" + ownerId + "-" + startedAt;
    }
}
