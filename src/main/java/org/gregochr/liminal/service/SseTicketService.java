package org.gregochr.liminal.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Short-lived tickets that authenticate an SSE stream, so the JWT never enters a URL.
 *
 * <p>{@code EventSource} cannot set an {@code Authorization} header, and the previous answer
 * was to accept the JWT as a query parameter — on <em>every</em> endpoint, not just this one.
 * Those tokens live seven days and land in Cloudflare and Tomcat access logs, browser history
 * and {@code Referer} headers, none of which are under this application's control. A leaked
 * URL was a week of full account access.
 *
 * <p>A ticket is worth {@value #TTL_SECONDS} seconds and grants exactly one thing: the event
 * stream for one user. It cannot be replayed against the REST API.
 *
 * <h2>Why not strictly single-use</h2>
 *
 * <p>A ticket stays valid for its whole (short) window and is then discarded. {@code EventSource} retries a dropped
 * connection with the same URL, which a ticket consumed on first use would refuse. The web app now closes the stream on
 * any error and asks for a new ticket ({@code frontend/src/sse.js}), so single use is open to a later change.
 *
 * <h2>Single instance only</h2>
 *
 * <p>Held in memory, so a ticket issued by one node is unknown to another. That is fine
 * today — there is one instance — but V1 clustering will need shared storage or a signed,
 * stateless ticket.
 */
@Service
@Slf4j
public class SseTicketService {

    public static final int TTL_SECONDS = 60;
    private static final int TICKET_BYTES = 32;

    private final SecureRandom random = new SecureRandom();
    private final Map<String, Ticket> tickets = new ConcurrentHashMap<>();

    private record Ticket(Long userId, Instant expiresAt) {
        boolean isExpired() {
            return Instant.now().isAfter(expiresAt);
        }
    }

    /** Issues a random ticket, valid for a minute, that lets the user's browser open the event stream. */
    public String issue(Long userId) {
        purgeExpired();

        byte[] bytes = new byte[TICKET_BYTES];
        random.nextBytes(bytes);
        String ticket = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);

        tickets.put(ticket, new Ticket(userId, Instant.now().plusSeconds(TTL_SECONDS)));
        log.debug("SSE ticket issued — userId={}, ttl={}s", userId, TTL_SECONDS);
        return ticket;
    }

    /**
     * The user this ticket belongs to, if it is valid and unexpired.
     *
     * <p>An expired ticket is removed on the way out rather than left to accumulate.
     */
    public Optional<Long> resolve(String ticket) {
        if (ticket == null || ticket.isBlank()) {
            return Optional.empty();
        }
        Ticket found = tickets.get(ticket);
        if (found == null) {
            return Optional.empty();
        }
        if (found.isExpired()) {
            tickets.remove(ticket);
            return Optional.empty();
        }
        return Optional.of(found.userId());
    }

    /**
     * Drops expired tickets.
     *
     * <p>Called on issue rather than on a schedule: tickets only accumulate when they are
     * being created, so the cheapest place to clean up is where the growth happens. With a
     * {@value #TTL_SECONDS}-second TTL the map stays tiny regardless.
     */
    private void purgeExpired() {
        tickets.entrySet().removeIf(e -> e.getValue().isExpired());
    }

    /** Package-private for tests. */
    int size() {
        return tickets.size();
    }
}
