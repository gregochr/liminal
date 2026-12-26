package org.gregochr.liminal.config;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.Filter;
import org.gregochr.liminal.model.User;
import org.gregochr.liminal.repository.UserRepository;
import org.gregochr.liminal.service.JwtService;
import org.gregochr.liminal.service.SignedInUsers;
import org.gregochr.liminal.service.SseTicketService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.annotation.AnnotatedBeanDefinitionReader;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.support.GenericWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.time.Clock;
import java.time.Duration;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Who may reach what, through the real filter chain built afresh for each test. */
class SecurityConfigTest {

    private static final String SECRET = "test-secret-key-that-is-at-least-32-bytes-long";
    private static final String CONSOLE = "/h2-console/login.do";
    private static final String ALARMS = "/api/alarms";
    private static final String EVENTS = "/api/events";

    /** Answers every path a rule names, so that a refusal can only be the chain's. */
    @RestController
    static class Everything {
        @RequestMapping({"/api/auth/register", "/api/auth/login", "/actuator/health", "/api/events",
            "/api/events/ticket", "/api/alarms", "/h2-console/login.do", "/index.html"})
        String ok() {
            return "ok";
        }
    }

    @Configuration
    @EnableWebMvc
    static class Web {
    }

    private final JwtService jwt = new JwtService(SECRET, null);
    private final SseTicketService tickets = new SseTicketService();
    private final UserRepository users = mock(UserRepository.class);
    private GenericWebApplicationContext context;
    private MockMvc mvc;

    private void start(String... profiles) {
        when(users.findById(7L)).thenReturn(Optional.of(User.builder().username("alice").build()));
        context = new GenericWebApplicationContext();
        context.setServletContext(new MockServletContext());
        context.getEnvironment().setActiveProfiles(profiles);
        context.registerBean(JwtAuthenticationFilter.class, () -> new JwtAuthenticationFilter(jwt, tickets,
            new SignedInUsers(users, Runnable::run, Clock.systemUTC(), Duration.ofSeconds(1))));
        new AnnotatedBeanDefinitionReader(context).register(Web.class, SecurityConfig.class, Everything.class);
        context.refresh();
        mvc = MockMvcBuilders.webAppContextSetup(context)
            .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
            .build();
    }

    @AfterEach
    void close() {
        SecurityContextHolder.clearContext();
        if (context != null) {
            context.close();
        }
    }

    private int status(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request).andReturn().getResponse().getStatus();
    }

    private MockHttpServletRequestBuilder signedIn(String path) {
        return get(path).header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt.generateToken(7L, "alice"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/auth/register", "/api/auth/login", "/actuator/health", "/index.html"})
    void publicPathsNeedNoToken(String path) throws Exception {
        start();

        assertThat(status(post(path))).isEqualTo(200);
    }

    @ParameterizedTest
    @ValueSource(strings = {ALARMS, EVENTS, "/api/events/ticket", "/api/anything/else"})
    void theRestOfTheApiAnswers401WithoutASignIn(String path) throws Exception {
        start();

        assertThat(status(get(path))).isEqualTo(401);
        assertThat(status(get(path).header(HttpHeaders.AUTHORIZATION, "Bearer forged"))).isEqualTo(401);
    }

    @Test
    void aTokenReachesTheApiAndTheStreamWithoutASessionOrACookie() throws Exception {
        start();

        MvcResult result = mvc.perform(signedIn(ALARMS)).andReturn();

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        assertThat(result.getRequest().getSession(false)).isNull();
        assertThat(result.getResponse().getCookies()).isEmpty();
        assertThat(status(signedIn(EVENTS))).isEqualTo(200);
        assertThat(status(get(ALARMS))).isEqualTo(401);
    }

    @Test
    void aStreamTicketReachesTheStreamAndNothingElse() throws Exception {
        start();
        String ticket = tickets.issue(7L);

        assertThat(status(get(EVENTS).param("ticket", ticket))).isEqualTo(200);
        assertThat(status(get(ALARMS).param("ticket", ticket))).isEqualTo(403);
        assertThat(status(post("/api/events/ticket").param("ticket", ticket))).isEqualTo(403);
    }

    @Test
    void anAsyncDispatchOfAnAcceptedRequestIsLetThrough() throws Exception {
        start();

        assertThat(status(get(ALARMS).with(request -> {
            request.setDispatcherType(DispatcherType.ASYNC);
            return request;
        }))).isEqualTo(200);
    }

    @Test
    void outsideProductionTheDatabaseConsoleIsOpenAndMayBeFramedByItself() throws Exception {
        start("dev");

        MvcResult result = mvc.perform(get(CONSOLE)).andReturn();

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        assertThat(result.getResponse().getHeader("X-Frame-Options")).isEqualTo("SAMEORIGIN");
    }

    @Test
    void inProductionTheDatabaseConsoleIsRefusedToEverybody() throws Exception {
        start("prod");

        assertThat(status(get(CONSOLE))).isEqualTo(401);
        assertThat(status(signedIn(CONSOLE))).isEqualTo(403);
        assertThat(status(get("/index.html"))).isEqualTo(200);
    }

    @Test
    void passwordsAreHashedWithBCrypt() {
        start();

        PasswordEncoder encoder = context.getBean(PasswordEncoder.class);

        assertThat(encoder).isInstanceOf(BCryptPasswordEncoder.class);
        assertThat(encoder.matches("test", encoder.encode("test"))).isTrue();
    }
}
