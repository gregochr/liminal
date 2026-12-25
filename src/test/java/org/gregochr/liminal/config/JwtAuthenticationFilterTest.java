package org.gregochr.liminal.config;

import jakarta.servlet.DispatcherType;
import org.gregochr.liminal.model.User;
import org.gregochr.liminal.repository.UserRepository;
import org.gregochr.liminal.service.JwtService;
import org.gregochr.liminal.service.SignedInUsers;
import org.gregochr.liminal.service.SseTicketService;
import org.gregochr.liminal.support.MutableClock;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.io.IOException;
import java.time.Duration;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class JwtAuthenticationFilterTest {

    private final JwtService jwtService = new JwtService("test-secret-key-that-is-at-least-32-bytes-long", null);
    private final SseTicketService tickets = new SseTicketService();
    private final UserRepository users = mock(UserRepository.class);
    private final JwtAuthenticationFilter filter = new JwtAuthenticationFilter(jwtService, tickets,
        new SignedInUsers(users, Runnable::run, new MutableClock(), Duration.ofSeconds(1)));
    private final MockHttpServletRequest request = new MockHttpServletRequest();
    private final MockFilterChain chain = new MockFilterChain();

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    /** Filters the request, checks that it was passed on, and says who it is now. */
    private Authentication filtered() throws jakarta.servlet.ServletException, IOException {
        SecurityContextHolder.clearContext();
        filter.doFilter(request, new MockHttpServletResponse(), chain);
        assertThat(chain.getRequest()).isSameAs(request);
        return SecurityContextHolder.getContext().getAuthentication();
    }

    private void bearer(String token) {
        request.addHeader("Authorization", "Bearer " + token);
    }

    private void stored(String username) {
        when(users.findById(42L)).thenReturn(Optional.of(User.builder().username(username).build()));
    }

    @Test
    void aTokenWhoseIdIsNowSomebodyElsesDoesNotAuthenticate() throws Exception {
        stored("bob");
        bearer(jwtService.generateToken(42L, "alice"));

        assertThat(filtered()).isNull();
    }

    @Test
    void aBearerTokenAuthenticatesItsUserWithTheFullRole() throws Exception {
        stored("alice");
        bearer(jwtService.generateToken(42L, "alice"));

        Authentication auth = filtered();

        assertThat(auth.getPrincipal()).isEqualTo(42L);
        assertThat(auth.getDetails()).isEqualTo("alice");
        assertThat(auth.getAuthorities()).extracting("authority").containsExactly("ROLE_USER");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"Bearer invalid.token.here", "Basic abc123"})
    void anythingElseInTheHeaderAuthenticatesNobody(String header) throws Exception {
        if (header != null) {
            request.addHeader("Authorization", header);
        }

        assertThat(filtered()).isNull();
    }

    @Test
    void aTokenWithoutItsSchemeIsNotTakenAsOne() throws Exception {
        request.addHeader("Authorization", "Basic. " + jwtService.generateToken(42L, "alice"));

        assertThat(filtered()).isNull();
    }

    @Test
    void aJwtInTheQueryStringDoesNotAuthenticate() throws Exception {
        // Tokens live seven days: a URL from an access log or a Referer header must be worth nothing.
        request.setParameter("token", jwtService.generateToken(42L, "alice"));

        assertThat(filtered()).isNull();
    }

    @Test
    void aTicketAuthenticatesWithTheStreamRoleOnly() throws Exception {
        request.setParameter("ticket", tickets.issue(42L));

        Authentication auth = filtered();

        assertThat(auth.getPrincipal()).isEqualTo(42L);
        assertThat(auth.getAuthorities()).extracting("authority").containsExactly("ROLE_STREAM");
    }

    @Test
    void anUnknownTicketDoesNotAuthenticate() throws Exception {
        request.setParameter("ticket", "forged");

        assertThat(filtered()).isNull();
    }

    @Test
    void anAsyncDispatchIsNotAuthenticatedAgain() throws Exception {
        bearer(jwtService.generateToken(42L, "alice"));
        request.setDispatcherType(DispatcherType.ASYNC);

        assertThat(filtered()).isNull();
    }
}
