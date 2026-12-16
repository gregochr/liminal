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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.filter;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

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

        filter.doFilterInternal(request, response, filterChain);

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        verify(filterChain).doFilter(request, response);
    }

    // -- Tickets authenticate the stream, and only the stream --

    @Test
    void aValidTicketAuthenticatesWithTheStreamRoleOnly() throws Exception {
        String ticket = ticketService.issue(42L);
        when(request.getHeader("Authorization")).thenReturn(null);
        when(request.getParameter("ticket")).thenReturn(ticket);

        filter.doFilterInternal(request, response, filterChain);

        var auth = SecurityContextHolder.getContext().getAuthentication();
        assertThat(auth).isNotNull();
        assertThat(auth.getPrincipal()).isEqualTo(42L);

        // This is what makes a leaked stream URL worthless against the rest of the API.
        // SecurityConfig requires ROLE_USER on /api/** and allows ROLE_STREAM only on
        // /api/events, so the scope is enforced by the authorization layer rather than by a
        // path comparison in the filter — which is also why CodeQL's user-controlled-bypass
        // finding against the old version was fair.
        assertThat(auth.getAuthorities()).extracting("authority")
                .containsExactly("ROLE_STREAM")
                .doesNotContain("ROLE_USER");
    }

    @Test
    void aBearerJwtAuthenticatesWithTheFullUserRole() throws Exception {
        String token = jwtService.generateToken(42L, "alice");
        when(request.getHeader("Authorization")).thenReturn("Bearer " + token);

        filter.doFilterInternal(request, response, filterChain);

        assertThat(SecurityContextHolder.getContext().getAuthentication().getAuthorities())
                .extracting("authority").containsExactly("ROLE_USER");
    }

    @Test
    void anUnknownTicketDoesNotAuthenticate() throws Exception {
        when(request.getHeader("Authorization")).thenReturn(null);
        when(request.getParameter("ticket")).thenReturn("forged");

        filter.doFilterInternal(request, response, filterChain);

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }
}
