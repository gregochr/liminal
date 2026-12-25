package org.gregochr.liminal.controller;

import org.gregochr.liminal.model.User;
import org.gregochr.liminal.service.ClientAddresses;
import org.gregochr.liminal.service.JwtService;
import org.gregochr.liminal.service.LoginThrottleService;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletRequestWrapper;
import jakarta.servlet.http.HttpServletRequest;
import org.gregochr.liminal.service.UserService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** Registration and login. */
@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final UserService userService;
    private final JwtService jwtService;
    private final LoginThrottleService loginThrottleService;
    private final ClientAddresses clientAddresses;

    /** Creates the controller with the user, token and login-throttling services. */
    public AuthController(UserService userService, JwtService jwtService,
                          LoginThrottleService loginThrottleService, ClientAddresses clientAddresses) {
        this.userService = userService;
        this.jwtService = jwtService;
        this.loginThrottleService = loginThrottleService;
        this.clientAddresses = clientAddresses;
    }

    // -- Register & Login --

    /** Registers a new user and returns a token for them. */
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

    /** Checks a username and password and returns a token, or 401, or 429 once the login throttle trips. */
    @PostMapping("/login")
    public ResponseEntity<?> login(@RequestBody Map<String, String> body,
                                   HttpServletRequest request) {
        String username = body.get("username");
        String password = body.get("password");
        String clientIp = clientAddresses.of(peer(request), request.getHeader("CF-Connecting-IP"));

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

    /** The connection's own address: the forwarded-header filter's wrapper would give what the caller wrote. */
    private static String peer(HttpServletRequest request) {
        ServletRequest connection = request;
        while (connection instanceof ServletRequestWrapper wrapper) {
            connection = wrapper.getRequest();
        }
        return connection.getRemoteAddr();
    }
}
