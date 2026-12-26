package org.gregochr.liminal.controller;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import org.gregochr.liminal.model.User;
import org.gregochr.liminal.service.ClientAddresses;
import org.gregochr.liminal.service.FieldsException;
import org.gregochr.liminal.service.JwtService;
import org.gregochr.liminal.service.LoginThrottleService;
import org.gregochr.liminal.service.UserService;
import org.gregochr.liminal.support.MutableClock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class AuthControllerTest {

    private static final String WRONG = "Invalid username or password";
    private static final String HERE = "203.0.113.7";
    private static final String REGISTRATION =
        "{\"username\":\"alice\",\"displayName\":\"Alice\",\"password\":\"pass123\"}";

    @Mock private UserService userService;
    @Mock private JwtService jwtService;

    private final MutableClock clock = new MutableClock();
    private AuthController controller;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        // A real throttle: a mock would fake the 429 rather than show it. The tunnel is at HERE.
        controller = new AuthController(userService, jwtService, new LoginThrottleService(clock),
            new ClientAddresses(HERE));
        mvc = Mvc.of(controller);
    }

    private ResultActions send(String path, String body, String from) throws Exception {
        return mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(body)
            .with(request -> {
                request.setRemoteAddr(from);
                return request;
            }));
    }

    private ResultActions login(String password, String from) throws Exception {
        return send("/api/auth/login", "{\"username\":\"alice\",\"password\":\"" + password + "\"}", from);
    }

    private void refuse(String password) {
        when(userService.authenticate("alice", password)).thenThrow(new IllegalArgumentException(WRONG));
    }

    private void accept(String password) {
        when(userService.authenticate("alice", password))
            .thenReturn(User.builder().id(Mvc.USER).username("alice").build());
        when(jwtService.generateToken(Mvc.USER, "alice")).thenReturn("jwt-token");
    }

    @Test
    void registeringAnswers201WithATokenForTheNewUser() throws Exception {
        when(userService.register("alice", "Alice", "pass123"))
            .thenReturn(User.builder().id(Mvc.USER).username("alice").build());
        when(jwtService.generateToken(Mvc.USER, "alice")).thenReturn("jwt-token");

        send("/api/auth/register", REGISTRATION, HERE)
            .andExpect(status().isCreated())
            .andExpect(content().json("{\"token\":\"jwt-token\"}", JsonCompareMode.STRICT));
    }

    @Test
    void registeringATakenNameAnswers409() throws Exception {
        when(userService.register("alice", "Alice", "pass123"))
            .thenThrow(new IllegalArgumentException("Username already taken: alice"));

        send("/api/auth/register", REGISTRATION, HERE)
            .andExpect(status().isConflict())
            .andExpect(content().json("{\"error\":\"Username already taken: alice\"}", JsonCompareMode.STRICT));
    }

    @Test
    void registeringWithABadFieldAnswers400NamingIt() throws Exception {
        when(userService.register(null, null, null))
            .thenThrow(new FieldsException(Map.of("username", "Choose a username.")));

        send("/api/auth/register", "{}", HERE)
            .andExpect(status().isBadRequest())
            .andExpect(content().json("{\"error\":\"Please check what you entered.\","
                + "\"fields\":{\"username\":\"Choose a username.\"}}", JsonCompareMode.STRICT));
    }

    @Test
    void theRightPasswordAnswersAToken() throws Exception {
        accept("pass123");

        login("pass123", HERE).andExpect(status().isOk())
            .andExpect(content().json("{\"token\":\"jwt-token\"}", JsonCompareMode.STRICT));
    }

    @Test
    void theWrongPasswordAnswers401() throws Exception {
        refuse("wrong");

        login("wrong", HERE).andExpect(status().isUnauthorized())
            .andExpect(content().json("{\"error\":\"" + WRONG + "\"}", JsonCompareMode.STRICT));
    }

    @Test
    void repeatedFailuresAreThrottledWithoutCheckingThePasswordAndSayHowLongToWait() throws Exception {
        refuse("wrong");
        for (int i = 0; i < 5; i++) {
            login("wrong", HERE).andExpect(status().isUnauthorized());
        }
        clock.advance(Duration.ofMinutes(1));

        login("wrong", HERE).andExpect(status().isTooManyRequests())
            .andExpect(header().string("Retry-After", "840"))
            .andExpect(content().json("{\"error\":\"Too many failed attempts. Try again later.\"}",
                JsonCompareMode.STRICT));
        verify(userService, times(5)).authenticate("alice", "wrong");
        // Another address has its own count.
        login("wrong", "203.0.113.8").andExpect(status().isUnauthorized());
    }

    @Test
    void behindTheTunnelEachCallerCloudflareNamesHasItsOwnCount() throws Exception {
        refuse("wrong");
        for (int i = 0; i < 5; i++) {
            fromTunnel("203.0.113.20").andExpect(status().isUnauthorized());
        }

        fromTunnel("203.0.113.20").andExpect(status().isTooManyRequests());
        fromTunnel("203.0.113.21").andExpect(status().isUnauthorized());
    }

    private ResultActions fromTunnel(String connecting) throws Exception {
        return mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
            .content("{\"username\":\"alice\",\"password\":\"wrong\"}")
            .header("CF-Connecting-IP", connecting)
            .with(request -> {
                request.setRemoteAddr(HERE);
                return request;
            }));
    }

    @Test
    void theAddressIsTheConnectionsOwnBeneathWhatAFilterPutsOverIt() {
        refuse("wrong");
        Map<String, String> body = Map.of("username", "alice", "password", "wrong");
        for (int i = 0; i < 5; i++) {
            assertThat(controller.login(body, claiming("198.51.100." + i)).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        }

        assertThat(controller.login(body, claiming("198.51.100.9")).getStatusCode())
            .isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
    }

    /** A request from one connection, wrapped twice, the outer wrapper giving the address the caller wrote. */
    private static HttpServletRequest claiming(String address) {
        MockHttpServletRequest connection = new MockHttpServletRequest();
        connection.setRemoteAddr("192.0.2.1");
        return new HttpServletRequestWrapper(new HttpServletRequestWrapper(connection)) {
            @Override
            public String getRemoteAddr() {
                return address;
            }
        };
    }

    @Test
    void aCorrectPasswordForgetsTheFailuresForThatName() throws Exception {
        refuse("wrong");
        accept("right");
        for (int i = 0; i < 4; i++) {
            login("wrong", HERE).andExpect(status().isUnauthorized());
        }
        login("right", HERE).andExpect(status().isOk());

        login("wrong", HERE).andExpect(status().isUnauthorized());
        login("wrong", HERE).andExpect(status().isUnauthorized());
    }
}
