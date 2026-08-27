package org.gregochr.liminal.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.gregochr.liminal.service.JwtService;
import org.gregochr.liminal.service.SseTicketService;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.DispatcherType;
import java.io.IOException;
import java.util.List;

@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private final JwtService jwtService;
    private final SseTicketService sseTicketService;

    public JwtAuthenticationFilter(JwtService jwtService, SseTicketService sseTicketService) {
        this.jwtService = jwtService;
        this.sseTicketService = sseTicketService;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        // Async dispatches (e.g. SSE emitter completion) have no auth header — skip
        return request.getDispatcherType() == DispatcherType.ASYNC;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String header = request.getHeader("Authorization");

        if (header != null && header.startsWith("Bearer ")) {
            String token = header.substring(7);
            if (jwtService.isValid(token)) {
                authenticate(jwtService.extractUserId(token), jwtService.extractUsername(token));
            }
        } else if (isEventStream(request)) {
            // EventSource cannot set headers, so the stream authenticates with a short-lived
            // ticket instead. The JWT itself is never accepted from a query parameter: it
            // lives seven days and would end up in access logs, browser history and Referer
            // headers, none of which this application controls. And the fallback used to
            // apply to EVERY endpoint, not just this one.
            sseTicketService.resolve(request.getParameter("ticket"))
                    .ifPresent(userId -> authenticate(userId, null));
        }

        filterChain.doFilter(request, response);
    }

    private void authenticate(Long userId, String username) {
        UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(
                userId, null, List.of(new SimpleGrantedAuthority("ROLE_USER")));
        auth.setDetails(username);
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    /** The one endpoint that cannot send an Authorization header. */
    private static boolean isEventStream(HttpServletRequest request) {
        return "/api/events".equals(request.getRequestURI());
    }
}
