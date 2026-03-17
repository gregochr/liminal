package org.gregochr.liminal.controller;

import lombok.extern.slf4j.Slf4j;
import org.gregochr.liminal.model.User;
import org.gregochr.liminal.service.JwtService;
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

    public AuthController(UserService userService,
                          JwtService jwtService,
                          SpotifyOAuthService spotifyOAuthService,
                          SonosOAuthService sonosOAuthService) {
        this.userService = userService;
        this.jwtService = jwtService;
        this.spotifyOAuthService = spotifyOAuthService;
        this.sonosOAuthService = sonosOAuthService;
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
    public ResponseEntity<?> login(@RequestBody Map<String, String> body) {
        String username = body.get("username");
        String password = body.get("password");

        try {
            User user = userService.authenticate(username, password);
            String token = jwtService.generateToken(user.getId(), user.getUsername());
            return ResponseEntity.ok(Map.of("token", token));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("error", e.getMessage()));
        }
    }

    // -- Spotify OAuth --

    @GetMapping("/spotify/login")
    public void spotifyLogin(HttpServletResponse response) throws IOException {
        String state = UUID.randomUUID().toString();
        Long userId = resolveCurrentUserId();
        String authorizeUrl = spotifyOAuthService.buildAuthorizeUrl(userId, state);
        response.sendRedirect(authorizeUrl);
    }

    @GetMapping("/spotify/callback")
    public ResponseEntity<String> spotifyCallback(
            @RequestParam("code") String code,
            @RequestParam("state") String state) {
        try {
            Long userId = resolveCurrentUserId();
            spotifyOAuthService.exchangeCodeForTokens(userId, code);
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
        String state = userId + ":" + UUID.randomUUID();
        String authorizeUrl = sonosOAuthService.buildAuthorizeUrl(state);
        response.sendRedirect(authorizeUrl);
    }

    @GetMapping("/sonos/callback")
    public void sonosCallback(
            @RequestParam("code") String code,
            @RequestParam("state") String state,
            HttpServletResponse response) throws IOException {
        try {
            Long userId = extractUserIdFromState(state);
            sonosOAuthService.exchangeCodeForTokens(userId, code);
            response.sendRedirect("/?sonos=connected");
        } catch (Exception e) {
            log.error("Sonos OAuth callback failed", e);
            response.sendRedirect("/?sonos=error");
        }
    }

    private Long extractUserIdFromState(String state) {
        try {
            return Long.parseLong(state.split(":")[0]);
        } catch (Exception e) {
            throw new IllegalArgumentException("Invalid OAuth state parameter");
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
