package org.gregochr.liminal.session;

import java.time.Instant;

/**
 * What a screen shows of a session.
 *
 * @param id the session
 * @param userId whose it is
 * @param volume the room's volume, if known
 * @param startAt when the fade started, if one has
 * @param endAt when the fade ends, if one has
 * @param failures how many points of the fade have failed in a row
 */
public record SessionView(SessionId id, long userId, Integer volume, Instant startAt, Instant endAt, int failures) {
}
