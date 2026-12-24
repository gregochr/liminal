package org.gregochr.liminal.session;

import java.time.Instant;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A session's identity, which its ramp keys carry.
 *
 * @param kind sleep or wake
 * @param ownerId the user for a sleep, the alarm for a wake
 * @param startedAt when it started, or for a wake the firing time, in epoch seconds
 */
public record SessionId(SessionKind kind, long ownerId, long startedAt) {

    private static final Pattern KEY = Pattern.compile("(sleep|dusk|wake)-(\\d{1,18})-(\\d{1,18})");

    static SessionId sleep(long userId, Instant startedAt) {
        return new SessionId(SessionKind.SLEEP, userId, startedAt.getEpochSecond());
    }

    static SessionId wake(long alarmId, Instant firedAt) {
        return new SessionId(SessionKind.WAKE, alarmId, firedAt.getEpochSecond());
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

    /**
     * Reads the identity from a ramp key of this service; another client's key, or one of the other service's forms,
     * is empty.
     */
    static Optional<SessionId> parse(ServiceKind service, String rampKey) {
        Matcher matcher = KEY.matcher(rampKey == null ? "" : rampKey);
        if (!matcher.matches() || matcher.group(1).equals(service == ServiceKind.SONOS ? "dusk" : "sleep")) {
            return Optional.empty();
        }
        SessionKind kind = "wake".equals(matcher.group(1)) ? SessionKind.WAKE : SessionKind.SLEEP;
        return Optional.of(new SessionId(kind, Long.parseLong(matcher.group(2)), Long.parseLong(matcher.group(3))));
    }
}
