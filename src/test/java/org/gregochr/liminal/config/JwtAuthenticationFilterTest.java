package org.gregochr.liminal.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.gregochr.liminal.service.JwtService;
import org.gregochr.liminal.service.SseTicketService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.context.SecurityContextHolder;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class JwtAuthenticationFilterTest {

    @Mock private HttpServletRequest request;
    @Mock private HttpServletResponse response;
    @Mock private FilterChain filterChain;

    private JwtService jwtService;
    private JwtAuthenticationFilter filter;
    private SseTicketService ticketService;

    @BeforeEach
    void setUp() {
        jwtService = new JwtService("test-secret-key-that-is-at-least-32-bytes-long", null);
        ticketService = new SseTicketService();
        filter = new JwtAuthenticationFilter(jwtService, ticketService);
        SecurityContextHolder.clearContext();
    }

    @Test
    void validToken_setsAuthentication() throws Exception {
        String token = jwtService.generateToken(42L, "alice");
        when(request.getHeader("Authorization")).thenReturn("Bearer " + token);

        filter.doFilterInternal(request, response, filterChain);

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNotNull();
        assertThat(SecurityContextHolder.getContext().getAuthentication().getPrincipal()).isEqualTo(42L);
        verify(filterChain).doFilter(request, response);
    }

    @Test
    void noHeader_doesNotSetAuthentication() throws Exception {
        when(request.getHeader("Authorization")).thenReturn(null);

        filter.doFilterInternal(request, response, filterChain);

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        verify(filterChain).doFilter(request, response);
    }

    @Test
    void invalidToken_doesNotSetAuthentication() throws Exception {
        when(request.getHeader("Authorization")).thenReturn("Bearer invalid.token.here");

        filter.doFilterInternal(request, response, filterChain);

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        verify(filterChain).doFilter(request, response);
    }

    @Test
    void nonBearerHeader_doesNotSetAuthentication() throws Exception {
        when(request.getHeader("Authorization")).thenReturn("Basic abc123");

        filter.doFilterInternal(request, response, filterChain);

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        verify(filterChain).doFilter(request, response);
    }

    // -- The JWT is no longer accepted from a URL, anywhere --

    @Test
    void aJwtInTheQueryStringNoLongerAuthenticates() throws Exception {
        // This test previously asserted the opposite. The fallback applied to EVERY endpoint,
        // and those tokens live 7 days, so a URL captured from an access log, browser history
        // or a Referer header was a week of full account access.
        String token = jwtService.generateToken(42L, "alice");
        when(request.getHeader("Authorization")).thenReturn(null);
        lenient().when(request.getParameter("token")).thenReturn(token);
        when(request.getRequestURI()).thenReturn("/api/alarms");

        filter.doFilterInternal(request, response, filterChain);

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        verify(filterChain).doFilter(request, response);
    }

    @Test
    void aJwtInTheQueryStringDoesNotAuthenticateTheStreamEither() throws Exception {
        String token = jwtService.generateToken(42L, "alice");
        when(request.getHeader("Authorization")).thenReturn(null);
        lenient().when(request.getParameter("token")).thenReturn(token);
        when(request.getRequestURI()).thenReturn("/api/events");
        when(request.getParameter("ticket")).thenReturn(null);

        filter.doFilterInternal(request, response, filterChain);

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    // -- Tickets authenticate the stream, and only the stream --

    @Test
    void aValidTicketAuthenticatesTheEventStream() throws Exception {
        String ticket = ticketService.issue(42L);
        when(request.getHeader("Authorization")).thenReturn(null);
        when(request.getRequestURI()).thenReturn("/api/events");
        when(request.getParameter("ticket")).thenReturn(ticket);

        filter.doFilterInternal(request, response, filterChain);

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNotNull();
        assertThat(SecurityContextHolder.getContext().getAuthentication().getPrincipal()).isEqualTo(42L);
    }

    @Test
    void aTicketIsUselessAgainstTheRestApi() throws Exception {
        // The point of a ticket over a token: even if the stream URL leaks, it grants the
        // event stream and nothing else.
        String ticket = ticketService.issue(42L);
        when(request.getHeader("Authorization")).thenReturn(null);
        when(request.getRequestURI()).thenReturn("/api/alarms");
        lenient().when(request.getParameter("ticket")).thenReturn(ticket);

        filter.doFilterInternal(request, response, filterChain);

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    void anUnknownTicketDoesNotAuthenticate() throws Exception {
        when(request.getHeader("Authorization")).thenReturn(null);
        when(request.getRequestURI()).thenReturn("/api/events");
        when(request.getParameter("ticket")).thenReturn("forged");

        filter.doFilterInternal(request, response, filterChain);

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }
}
