package org.gregochr.liminal.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.gregochr.liminal.service.JwtService;
import org.gregochr.liminal.service.SseTicketService;
import org.gregochr.liminal.service.SignedInUsers;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.DispatcherType;
import java.io.IOException;
import java.util.List;

/** Authenticates a request from its bearer token, or from a short-lived stream ticket on the event stream. */
@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private final JwtService jwtService;
    private final SseTicketService sseTicketService;
    private final SignedInUsers users;

    /** Full API access, from a Bearer JWT. */
    static final String ROLE_USER = "ROLE_USER";

    /** The event stream and nothing else, from a short-lived ticket. */
    static final String ROLE_STREAM = "ROLE_STREAM";

    /** Creates the filter with the services that validate a bearer token and resolve a stream ticket. */
    public JwtAuthenticationFilter(JwtService jwtService, SseTicketService sseTicketService, SignedInUsers users) {
        this.jwtService = jwtService;
        this.sseTicketService = sseTicketService;
        this.users = users;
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
                // Validating a bearer token and authenticating on the result is the entire
                // job of this filter; the "user-controlled condition" is the signature check
                // itself. CodeQL's heuristic matches a call to a method named like an auth
                // operation guarded by request-derived data, so it fires on any JWT filter
                // written this way — note it did NOT fire when the same logic was inlined
                // rather than extracted, which is a shape difference, not a security one.
                //
                // Suppressed here, at one line, for one rule, rather than raising the
                // baseline: a baseline bump would also hide a genuine user-controlled bypass
                // somewhere else. The real finding this rule raised against an earlier
                // version of this change — authenticating based on a comparison of
                // request.getRequestURI() — was fixed rather than suppressed; see the
                // ROLE_STREAM scoping below.
                //
                // Recorded in .github/codeql-accepted.json rather than with a
                // `// codeql[...]` comment: those are applied by Code Scanning on upload,
                // which this repo cannot do, so the marker is simply never evaluated.
                Long userId = jwtService.extractUserId(token);
                String username = jwtService.extractUsername(token);
                if (users.stillNamed(userId, username)) {
                    authenticate(userId, username, ROLE_USER);
                }
            }
        } else {
            // EventSource cannot set headers, so the stream authenticates with a short-lived
            // ticket instead. The JWT itself is never accepted from a query parameter: it
            // lives seven days and would end up in access logs, browser history and Referer
            // headers, none of which this application controls.
            //
            // A ticket is granted ROLE_STREAM and nothing else, so it is accepted here on any
            // path and still cannot reach anything but the event stream — SecurityConfig
            // requires ROLE_USER everywhere else. The scope lives in the authorization rules
            // rather than in a path comparison in this filter, which is both the right place
            // for it and avoids deciding authentication from a user-controlled URI string.
            sseTicketService.resolve(request.getParameter("ticket"))
                    .ifPresent(userId -> authenticate(userId, null, ROLE_STREAM));
        }

        filterChain.doFilter(request, response);
    }

    private void authenticate(Long userId, String username, String role) {
        UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(
                userId, null, List.of(new SimpleGrantedAuthority(role)));
        auth.setDetails(username);
        SecurityContextHolder.getContext().setAuthentication(auth);
    }
}
