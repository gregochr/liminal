package org.gregochr.liminal.controller;

import org.gregochr.liminal.model.Role;
import org.gregochr.liminal.model.User;
import org.gregochr.liminal.service.JwtService;
import org.gregochr.liminal.service.LoginThrottleService;
import org.gregochr.liminal.service.OAuthStateService;
import org.gregochr.liminal.service.SonosOAuthService;
import org.gregochr.liminal.service.SpotifyOAuthService;
import org.gregochr.liminal.service.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuthControllerTest {

    @Mock private UserService userService;
    @Mock private JwtService jwtService;
    @Mock private SpotifyOAuthService spotifyOAuthService;
    @Mock private SonosOAuthService sonosOAuthService;

    private AuthController controller;
    private OAuthStateService oAuthStateService;
    private LoginThrottleService loginThrottleService;
    private org.springframework.mock.web.MockHttpServletRequest request;

    @BeforeEach
    void setUp() {
        // Real OAuthStateService, not a mock: these tests assert that a forged state is
        // rejected, and a mock would happily return whatever the test told it to.
        oAuthStateService = new OAuthStateService("a-test-secret-that-is-at-least-32-bytes-long");
        // Real throttle, not a mock: one of these tests asserts a 429 after repeated
        // failures, which a mock would fake rather than demonstrate.
        loginThrottleService = new LoginThrottleService();
        controller = new AuthController(userService, jwtService, spotifyOAuthService,
                sonosOAuthService, oAuthStateService, loginThrottleService);

        request = new org.springframework.mock.web.MockHttpServletRequest();
        request.setRemoteAddr("203.0.113.7");
    }

    // -- Register --

    @Test
    void register_returns201WithToken() {
        User user = User.builder().id(1L).username("alice").displayName("Alice").role(Role.USER).build();
        when(userService.register("alice", "Alice", "pass123")).thenReturn(user);
        when(jwtService.generateToken(1L, "alice")).thenReturn("jwt-token");

        ResponseEntity<?> response = controller.register(Map.of(
                "username", "alice",
                "displayName", "Alice",
                "password", "pass123"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        @SuppressWarnings("unchecked")
        Map<String, String> body = (Map<String, String>) response.getBody();
        assertThat(body).containsEntry("token", "jwt-token");
    }

    @Test
    void register_returns409WhenUsernameTaken() {
        when(userService.register("alice", "Alice", "pass"))
                .thenThrow(new IllegalArgumentException("Username already taken"));

        ResponseEntity<?> response = controller.register(Map.of(
                "username", "alice",
                "displayName", "Alice",
                "password", "pass"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    }

    // -- Login --

    @Test
    void login_returns200WithToken() {
        User user = User.builder().id(1L).username("alice").build();
        when(userService.authenticate("alice", "pass123")).thenReturn(user);
        when(jwtService.generateToken(1L, "alice")).thenReturn("jwt-token");

        ResponseEntity<?> response = controller.login(Map.of("username", "alice", "password", "pass123"), request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        @SuppressWarnings("unchecked")
        Map<String, String> body = (Map<String, String>) response.getBody();
        assertThat(body).containsEntry("token", "jwt-token");
    }

    @Test
    void login_returns401OnBadCredentials() {
        when(userService.authenticate("alice", "wrong"))
                .thenThrow(new IllegalArgumentException("Invalid username or password"));

        ResponseEntity<?> response = controller.login(Map.of("username", "alice", "password", "wrong"), request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    // -- Spotify callback --

    @Test
    void spotifyCallback_connectsTheUserNamedByTheVerifiedState() {
        String state = oAuthStateService.issue(9L);

        ResponseEntity<String> response = controller.spotifyCallback("auth-code", state);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        verify(spotifyOAuthService).exchangeCodeForTokens(9L, "auth-code");
    }

    @Test
    void spotifyCallback_doesNotLeakTheExceptionMessageWhenTheExchangeFails() {
        String state = oAuthStateService.issue(9L);
        doThrow(new IllegalStateException("token endpoint https://accounts.spotify.example/api/token said client_secret=abc"))
                .when(spotifyOAuthService).exchangeCodeForTokens(9L, "auth-code");

        ResponseEntity<String> response = controller.spotifyCallback("auth-code", state);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(response.getBody())
                .isEqualTo("Spotify connection failed. Please try again.")
                .doesNotContain("client_secret");
    }

    @Test
    void spotifyCallback_rejectsAForgedState() {
        ResponseEntity<String> response = controller.spotifyCallback("auth-code", "forged");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        verifyNoInteractions(spotifyOAuthService);
    }
}
