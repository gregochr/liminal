package org.gregochr.liminal.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class SseTicketServiceTest {

    private SseTicketService service;

    @BeforeEach
    void setUp() {
        service = new SseTicketService();
    }

    @Test
    void resolvesTheUserThatWasIssuedTheTicket() {
        String ticket = service.issue(42L);

        assertThat(service.resolve(ticket)).contains(42L);
    }

    @Test
    void doesNotResolveOneUsersTicketToAnother() {
        String forAlice = service.issue(42L);
        String forBob = service.issue(99L);

        assertThat(service.resolve(forAlice)).contains(42L);
        assertThat(service.resolve(forBob)).contains(99L);
        assertThat(forAlice).isNotEqualTo(forBob);
    }

    @Test
    void rejectsAnUnknownTicket() {
        assertThat(service.resolve("not-a-real-ticket")).isEmpty();
    }

    @Test
    void rejectsNullAndBlankTickets() {
        // A missing ?ticket= arrives as null; an empty one as "". Neither may authenticate.
        assertThat(service.resolve(null)).isEmpty();
        assertThat(service.resolve("")).isEmpty();
        assertThat(service.resolve("   ")).isEmpty();
    }

    @Test
    void ticketsAreUnguessable() {
        // 32 random bytes, url-safe base64. The check that matters is that two tickets for
        // the same user differ — a deterministic ticket would be derivable from the user id.
        String first = service.issue(42L);
        String second = service.issue(42L);

        assertThat(first).isNotEqualTo(second);
        assertThat(first.length()).isGreaterThanOrEqualTo(40);
    }

    @Test
    void anExpiredTicketNoLongerAuthenticates() throws Exception {
        String ticket = service.issue(42L);
        expire(ticket);

        assertThat(service.resolve(ticket))
                .as("a leaked stream URL must stop working, not last seven days like the JWT did")
                .isEmpty();
    }

    @Test
    void isReusableWithinItsWindow() {
        // Deliberately not single-use: EventSource reconnects on its own using the same URL,
        // so consuming the ticket on first use would turn a transient network blip into a
        // permanently dead stream — and the stream is how the UI knows an alarm is ringing.
        String ticket = service.issue(42L);

        assertThat(service.resolve(ticket)).contains(42L);
        assertThat(service.resolve(ticket)).contains(42L);
    }

    @Test
    void expiredTicketsAreNotRetainedForever() throws Exception {
        String stale = service.issue(42L);
        expire(stale);

        service.issue(99L);   // issuing purges

        assertThat(service.size())
                .as("expired tickets must not accumulate")
                .isEqualTo(1);
    }

    /** Rewrites a ticket's expiry into the past — cheaper and steadier than sleeping 60s. */
    @SuppressWarnings("unchecked")
    private void expire(String ticket) throws Exception {
        Field f = SseTicketService.class.getDeclaredField("tickets");
        f.setAccessible(true);
        Map<String, Object> tickets = (Map<String, Object>) f.get(service);
        Object existing = tickets.get(ticket);

        Field userIdField = existing.getClass().getDeclaredField("userId");
        userIdField.setAccessible(true);
        Long userId = (Long) userIdField.get(existing);

        var ctor = existing.getClass().getDeclaredConstructor(Long.class, Instant.class);
        ctor.setAccessible(true);
        tickets.put(ticket, ctor.newInstance(userId, Instant.now().minusSeconds(1)));
    }
}
