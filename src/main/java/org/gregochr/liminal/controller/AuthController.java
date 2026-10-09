package org.gregochr.liminal.controller;

import lombok.extern.slf4j.Slf4j;
import org.gregochr.liminal.model.User;
import org.gregochr.liminal.service.JwtService;
import org.gregochr.liminal.service.LoginThrottleService;
import jakarta.servlet.http.HttpServletRequest;
import org.gregochr.liminal.service.OAuthStateService;
import java.util.Optional;
import org.gregochr.liminal.service.SonosOAuthService;
import org.gregochr.liminal.service.SpotifyOAuthService;
import org.gregochr.liminal.service.UserService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/auth")
@Slf4j
public class AuthController {

    private final UserService userService;
    private final JwtService jwtService;
    private final SpotifyOAuthService spotifyOAuthService;
    private final SonosOAuthService sonosOAuthService;
    private final OAuthStateService oAuthStateService;
    private final LoginThrottleService loginThrottleService;

    public AuthController(UserService userService,
                          JwtService jwtService,
                          SpotifyOAuthService spotifyOAuthService,
                          SonosOAuthService sonosOAuthService,
                          OAuthStateService oAuthStateService,
                          LoginThrottleService loginThrottleService) {
        this.userService = userService;
        this.jwtService = jwtService;
        this.spotifyOAuthService = spotifyOAuthService;
        this.sonosOAuthService = sonosOAuthService;
        this.oAuthStateService = oAuthStateService;
        this.loginThrottleService = loginThrottleService;
    }

    // -- Register & Login --

    @PostMapping("/register")
    public ResponseEntity<?> register(@RequestBody Map<String, String> body) {
        String username = body.get("username");
        String displayName = body.get("displayName");
        String password = body.get("password");

        try {
            User user = userService.register(username, displayName, password);
            String token = jwtService.generateToken(user.getId(), user.getUsername());
            return ResponseEntity.status(HttpStatus.CREATED).body(Map.of("token", token));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", e.getMessage()));
        }
    }

    @PostMapping("/login")
    public ResponseEntity<?> login(@RequestBody Map<String, String> body,
                                   HttpServletRequest request) {
        String username = body.get("username");
        String password = body.get("password");
        String clientIp = request.getRemoteAddr();

        // Checked before the password, so a throttled caller costs nothing to refuse — the
        // whole point is not spending a bcrypt verification per guess.
        if (loginThrottleService.isBlocked(username, clientIp)) {
            long retryAfter = loginThrottleService.retryAfterSeconds(username, clientIp);
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .header("Retry-After", String.valueOf(retryAfter))
                    .body(Map.of("error", "Too many failed attempts. Try again later."));
        }

        try {
            User user = userService.authenticate(username, password);
            loginThrottleService.recordSuccess(username, clientIp);
            String token = jwtService.generateToken(user.getId(), user.getUsername());
            return ResponseEntity.ok(Map.of("token", token));
        } catch (IllegalArgumentException e) {
            loginThrottleService.recordFailure(username, clientIp);
            // The message is whatever UserService produced and is deliberately not made more
            // specific here: "no such user" versus "wrong password" is free account
            // enumeration against an endpoint with open registration.
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("error", e.getMessage()));
        }
    }

    // -- Spotify OAuth --

    @GetMapping("/spotify/login")
    public void spotifyLogin(HttpServletResponse response) throws IOException {
        Long userId = resolveCurrentUserId();
        // Signed and expiring, so the callback can trust who started this.
        String state = oAuthStateService.issue(userId);
        String authorizeUrl = spotifyOAuthService.buildAuthorizeUrl(userId, state);
        response.sendRedirect(authorizeUrl);
    }

    @GetMapping("/spotify/callback")
    public ResponseEntity<String> spotifyCallback(
            @RequestParam("code") String code,
            @RequestParam("state") String state) {
        // The user comes from the verified state, not the security context. This callback is
        // a top-level browser redirect from Spotify with no Authorization header, so
        // resolveCurrentUserId() could never succeed here — it failed every time, which is
        // why Spotify has never actually connected.
        Optional<Long> stateUser = oAuthStateService.verify(state);
        if (stateUser.isEmpty()) {
            log.warn("Spotify OAuth callback rejected — invalid or expired state");
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body("Spotify connection failed: invalid or expired authorization state.");
        }
        try {
            spotifyOAuthService.exchangeCodeForTokens(stateUser.get(), code);
            return ResponseEntity.ok("Spotify connected successfully. You can close this window.");
        } catch (Exception e) {
            log.error("Spotify OAuth callback failed", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body("Spotify connection failed: " + e.getMessage());
        }
    }

    // -- Sonos OAuth --

    @GetMapping("/sonos/login")
    public void sonosLogin(HttpServletResponse response) throws IOException {
        Long userId = resolveCurrentUserId();
        // Was userId + ":" + UUID, with the callback reading the id straight back out — so a
        // caller holding a valid Sonos authorization code could name someone else's id and
        // overwrite THEIR refresh token.
        String state = oAuthStateService.issue(userId);
        String authorizeUrl = sonosOAuthService.buildAuthorizeUrl(state);
        response.sendRedirect(authorizeUrl);
    }

    @GetMapping("/sonos/callback")
    public void sonosCallback(
            @RequestParam("code") String code,
            @RequestParam("state") String state,
            HttpServletResponse response) throws IOException {
        try {
            Long userId = oAuthStateService.verify(state)
                    .orElseThrow(() -> new IllegalArgumentException(
                            "Invalid or expired OAuth state parameter"));
            sonosOAuthService.exchangeCodeForTokens(userId, code);
            response.sendRedirect("/?sonos=connected");
        } catch (Exception e) {
            log.error("Sonos OAuth callback failed", e);
            response.sendRedirect("/?sonos=error");
        }
    }


    // -- Helpers --

    Long resolveCurrentUserId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof Long userId) {
            return userId;
        }
        throw new IllegalStateException("No authenticated user");
    }
}
