package org.gregochr.liminal.service;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreaker.State;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.gregochr.liminal.model.PlaybackConfig;
import org.gregochr.liminal.model.Role;
import org.gregochr.liminal.model.User;
import org.gregochr.liminal.repository.PlaybackConfigRepository;
import org.gregochr.liminal.repository.UserRepository;
import org.gregochr.sonos.SonosClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

import java.lang.reflect.Field;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * Proves the Sonos and Hue circuit breakers see failures that their client libraries swallow.
 *
 * <p>Both libraries report a failed call as an ordinary return value — {@code sonos-java-client}
 * answers {@code false}/{@code 0} from its reads, {@code hue-java-client} answers {@code false}
 * from its writes. A Resilience4j breaker only counts exceptions, so before the fix both
 * breakers recorded every one of those failures as a success and could never open.
 *
 * <p>These run the real beans through the real Spring AOP proxies with the real
 * {@code application.yml} breaker settings, and fail the actual wire (a 503 from Sonos, a
 * refused connection to the Hue bridge) rather than stubbing the swallowed return, which is the
 * one thing a mock would paper over.
 */
@SpringBootTest
@ActiveProfiles("test")
class SwallowedFailureBreakerIT {

    @Autowired private CircuitBreakerRegistry registry;

    // -- Sonos: sliding window 10, failure threshold 50% --

    @Nested
    class Sonos {

        private static final String GROUPS_URL =
                "https://api.ws.sonos.com/control/api/v1/households/hh-77/groups";
        private static final String PLAYBACK_URL =
                "https://api.ws.sonos.com/control/api/v1/groups/group-9/playback";
        private static final String VOLUME_URL =
                "https://api.ws.sonos.com/control/api/v1/groups/group-9/groupVolume";

        @Autowired private CircuitBreakerRegistry registry;
        @Autowired private SonosPlaybackService sonosPlaybackService;
        @Autowired private SonosClient sonosClient;

        private RestTemplate restTemplate;
        private ClientHttpRequestFactory originalRequestFactory;
        private MockRestServiceServer server;
        private final PlaybackConfig config = PlaybackConfig.builder()
                .sonosRefreshToken("refresh-abc")
                .sonosHouseholdId("hh-77")
                .build();
        private final List<String> devices = List.of("player-3");

        @BeforeEach
        void bindMockSonos() throws Exception {
            registry.circuitBreaker("sonos").reset();
            restTemplate = extractRestTemplate(sonosClient);
            // The RestTemplate belongs to a context other tests share; put it back afterwards
            originalRequestFactory = restTemplate.getRequestFactory();
            server = MockRestServiceServer.bindTo(restTemplate).ignoreExpectOrder(true).build();
        }

        @AfterEach
        void restoreRealSonos() {
            restTemplate.setRequestFactory(originalRequestFactory);
            registry.circuitBreaker("sonos").reset();
        }

        @Test
        void tenFailedPlaybackReadsOpenTheBreakerAndNotNine() {
            for (int i = 1; i <= 9; i++) {
                isPlayingAnswering(HttpStatus.SERVICE_UNAVAILABLE);
            }
            assertThat(sonosBreaker().getState())
                    .as("nine failed reads are below the ten-call window")
                    .isEqualTo(State.CLOSED);
            assertThat(sonosBreaker().getMetrics().getNumberOfFailedCalls())
                    .as("each failed read must be recorded as a failure, not a success")
                    .isEqualTo(9);

            isPlayingAnswering(HttpStatus.SERVICE_UNAVAILABLE);

            assertThat(sonosBreaker().getState())
                    .as("the tenth failed read fills the window at 100%, over the 50% threshold")
                    .isEqualTo(State.OPEN);
            assertThatThrownBy(() -> sonosPlaybackService.isPlaying(devices, config))
                    .as("with the breaker open, the call is rejected without reaching Sonos")
                    .isInstanceOf(CallNotPermittedException.class);
        }

        @Test
        void aFailedPlaybackReadThrowsRatherThanReportingNotPlaying() {
            // The answer a restart-on-"false" caller must never be given for a failed read
            expectPlaybackRead(HttpStatus.SERVICE_UNAVAILABLE);

            assertThatThrownBy(() -> sonosPlaybackService.isPlaying(devices, config))
                    .isInstanceOf(RuntimeException.class);
        }

        @Test
        void aPlaybackReadThatSonosAnswersWithPausedIsNotAFailure() {
            // The other half of the distinction: a real "not playing" is an answer, and must
            // not count against the breaker or throw.
            for (int i = 0; i < 10; i++) {
                server.reset();
                expectGroups();
                server.expect(requestTo(PLAYBACK_URL)).andRespond(withSuccess(
                        "{\"playbackState\":\"PLAYBACK_STATE_PAUSED\"}", MediaType.APPLICATION_JSON));
                assertThat(sonosPlaybackService.isPlaying(devices, config)).isFalse();
            }

            assertThat(sonosBreaker().getState()).isEqualTo(State.CLOSED);
            assertThat(sonosBreaker().getMetrics().getNumberOfFailedCalls()).isZero();
            assertThat(sonosBreaker().getMetrics().getNumberOfSuccessfulCalls()).isEqualTo(10);
        }

        @Test
        void fiveFailuresInTenOpenTheBreakerButFourDoNot() {
            // Threshold is 50%, inclusive: 4 of 10 stays closed, 5 of 10 opens.
            for (int i = 0; i < 6; i++) {
                isPlayingAnswering(HttpStatus.OK);
            }
            for (int i = 0; i < 4; i++) {
                isPlayingAnswering(HttpStatus.SERVICE_UNAVAILABLE);
            }
            assertThat(sonosBreaker().getState()).as("4 of 10 is 40%").isEqualTo(State.CLOSED);

            sonosBreaker().reset();
            for (int i = 0; i < 5; i++) {
                isPlayingAnswering(HttpStatus.OK);
            }
            for (int i = 0; i < 5; i++) {
                isPlayingAnswering(HttpStatus.SERVICE_UNAVAILABLE);
            }
            assertThat(sonosBreaker().getState()).as("5 of 10 is 50%").isEqualTo(State.OPEN);
        }

        @Test
        void tenFailedVolumeReadsOpenTheBreaker() {
            for (int i = 1; i <= 10; i++) {
                server.reset();
                expectGroups();
                server.expect(requestTo(VOLUME_URL)).andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
                try {
                    sonosPlaybackService.getVolume(devices, config);
                } catch (RuntimeException expected) {
                    // the point: it throws, so the breaker counts it
                }
            }

            assertThat(sonosBreaker().getState()).isEqualTo(State.OPEN);
        }

        private CircuitBreaker sonosBreaker() {
            return registry.circuitBreaker("sonos");
        }

        /** One status read; the playback endpoint answers with {@code status} (200 = playing). */
        private void isPlayingAnswering(HttpStatus status) {
            server.reset();
            expectPlaybackRead(status);
            try {
                sonosPlaybackService.isPlaying(devices, config);
            } catch (RuntimeException expected) {
                // A failed read throws now; the breaker has already recorded it by this point.
            }
        }

        private void expectPlaybackRead(HttpStatus status) {
            expectGroups();
            if (status == HttpStatus.OK) {
                server.expect(requestTo(PLAYBACK_URL)).andRespond(withSuccess(
                        "{\"playbackState\":\"PLAYBACK_STATE_PLAYING\"}", MediaType.APPLICATION_JSON));
            } else {
                server.expect(requestTo(PLAYBACK_URL)).andRespond(withStatus(status));
            }
        }

        /**
         * The real library resolves the group (and, once, refreshes the token) over HTTP before
         * the status read, so those two are answered here and the status read is the variable.
         */
        private void expectGroups() {
            server.expect(ExpectedCount.manyTimes(), requestTo("https://api.sonos.com/login/v3/oauth/access"))
                    .andExpect(method(HttpMethod.POST))
                    .andRespond(withSuccess("{\"access_token\":\"access-xyz\",\"expires_in\":3600}",
                            MediaType.APPLICATION_JSON));
            server.expect(requestTo(GROUPS_URL)).andRespond(withSuccess(
                    "{\"groups\":[{\"id\":\"group-9\",\"name\":\"Bedroom\",\"playerIds\":[\"player-3\"]}]}",
                    MediaType.APPLICATION_JSON));
        }

        private static RestTemplate extractRestTemplate(SonosClient client) throws Exception {
            for (Field f : SonosClient.class.getDeclaredFields()) {
                if (RestTemplate.class.isAssignableFrom(f.getType())) {
                    f.setAccessible(true);
                    return (RestTemplate) f.get(client);
                }
            }
            throw new AssertionError("SonosClient no longer holds a RestTemplate field");
        }
    }

    // -- Hue: sliding window 10, failure threshold 60% --

    @Nested
    class Hue {

        @Autowired private CircuitBreakerRegistry registry;
        @Autowired private HueService hueService;
        @Autowired private SleepService sleepService;
        @Autowired private UserRepository userRepository;
        @Autowired private PlaybackConfigRepository configRepository;

        /**
         * Nothing listens on port 1, so the real hue-java-client's connection is refused and it
         * answers {@code false} — exactly the swallowed failure, without a stub in sight.
         */
        private final PlaybackConfig config = PlaybackConfig.builder()
                .hueBridgeIp("127.0.0.1:1")
                .hueAppKey("app-key-not-used-by-a-refused-connection")
                .hueEnabled(true)
                .build();

        @BeforeEach
        void resetBreaker() {
            registry.circuitBreaker("hue").reset();
        }

        @AfterEach
        void resetBreakerAfter() {
            registry.circuitBreaker("hue").reset();
        }

        @Test
        void tenFailedBrightnessCommandsOpenTheBreakerAndNotNine() {
            for (int i = 1; i <= 9; i++) {
                brightnessIgnoringFailure();
            }
            assertThat(hueBreaker().getState()).as("nine failures are below the ten-call window")
                    .isEqualTo(State.CLOSED);
            assertThat(hueBreaker().getMetrics().getNumberOfFailedCalls())
                    .as("each refused command must be recorded as a failure, not a success")
                    .isEqualTo(9);

            brightnessIgnoringFailure();

            assertThat(hueBreaker().getState()).as("the tenth fills the window at 100%, over the 60% threshold")
                    .isEqualTo(State.OPEN);
        }

        @Test
        void tenFailedPowerCommandsOpenTheBreaker() {
            for (int i = 1; i <= 10; i++) {
                try {
                    hueService.setOn(List.of("gl-77"), true, config);
                } catch (Exception expected) {
                    // callers swallow this; see the contract test below
                }
            }

            assertThat(hueBreaker().getState()).isEqualTo(State.OPEN);
        }

        @Test
        void aFailedCommandSurfacesAsHueCommandExceptionNamingTheFailedLight() {
            assertThatThrownBy(() -> hueService.setBrightness(List.of("gl-77", "gl-78"), 50, config))
                    .isInstanceOfSatisfying(HueCommandException.class, e ->
                            assertThat(e.getFailedGroupedLightIds()).containsExactly("gl-77", "gl-78"));
        }

        @Test
        void aDeadBridgeNeverBreaksTheSleepStopFlowEvenAfterTheBreakerOpens() {
            // The contract: a Hue failure must never interrupt a wake or sleep flow. This runs
            // the real SleepService.stopSleep, which turns the lights off via the real
            // HueService, against a bridge that refuses every connection — before the breaker
            // opens, as it opens, and once it is open and rejecting calls outright.
            User user = userRepository.save(User.builder()
                    .username("hue-breaker-it").displayName("Hue Breaker IT")
                    .passwordHash("x").role(Role.USER).build());
            try {
                configRepository.save(PlaybackConfig.builder()
                        .user(user)
                        .sleepServiceType("CLASSIC_FM")
                        .sonosDeviceIds(List.of("player-3"))
                        .hueEnabled(true)
                        .hueBridgeIp("127.0.0.1:1")
                        .hueAppKey("app-key-not-used-by-a-refused-connection")
                        .hueRoomIds(List.of("gl-77"))
                        .build());

                for (int i = 1; i <= 15; i++) {
                    sleepService.markActive(user.getId());
                    assertThatNoException()
                            .as("stopSleep call %d must complete despite the dead bridge", i)
                            .isThrownBy(() -> sleepService.stopSleep(user.getId()));
                    assertThat(sleepService.isActive(user.getId())).isFalse();
                }

                assertThat(hueBreaker().getState())
                        .as("the dead bridge must have been counted, not silently absorbed")
                        .isEqualTo(State.OPEN);
            } finally {
                configRepository.deleteAll(configRepository.findByUserId(user.getId()).stream().toList());
                userRepository.delete(user);
            }
        }

        private CircuitBreaker hueBreaker() {
            return registry.circuitBreaker("hue");
        }

        private void brightnessIgnoringFailure() {
            try {
                hueService.setBrightness(List.of("gl-77"), 50, config);
            } catch (Exception expected) {
                // see aFailedCommandSurfaces... — the throw is what the breaker counts
            }
        }

    }
}
