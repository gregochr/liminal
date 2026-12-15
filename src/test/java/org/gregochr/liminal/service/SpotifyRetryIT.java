package org.gregochr.liminal.service;

import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.gregochr.liminal.model.PlaybackConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.RestTemplate;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * Proves the {@code @Retry(name = "spotify")} annotations are live in the real Spring context:
 * a transient Spotify failure is retried and recovers, and a persistent one stops after the
 * three attempts {@code application.yml} configures.
 *
 * <p>Retries here exist only through annotations and AOP, so nothing in the main code names the
 * {@code resilience4j-retry} module. If it ever left the application's runtime classpath the
 * annotation would stop doing anything, silently. This test goes through the real proxy and the
 * real wire format (a 503 from the HTTP layer), so an inert annotation fails it.
 */
@SpringBootTest
@ActiveProfiles("test")
class SpotifyRetryIT {

    private static final String VOLUME_URL = "https://api.spotify.com/v1/me/player/volume"
            + "?volume_percent=40&device_id=speaker-1";
    private static final String TOKEN_URL = "https://accounts.spotify.com/api/token";

    @Autowired private SpotifyPlaybackService spotify;
    @Autowired private RestTemplate restTemplate;
    @Autowired private CircuitBreakerRegistry circuitBreakers;

    private ClientHttpRequestFactory originalFactory;
    private MockRestServiceServer server;

    @BeforeEach
    void bindMockServer() {
        circuitBreakers.circuitBreaker("spotify").reset();
        // The RestTemplate belongs to a context other tests share; put it back afterwards
        originalFactory = restTemplate.getRequestFactory();
        server = MockRestServiceServer.bindTo(restTemplate).ignoreExpectOrder(true).build();
        server.expect(ExpectedCount.manyTimes(), requestTo(TOKEN_URL))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess("{\"access_token\":\"token-1\",\"expires_in\":3600}",
                        MediaType.APPLICATION_JSON));
    }

    @AfterEach
    void restore() {
        restTemplate.setRequestFactory(originalFactory);
        circuitBreakers.circuitBreaker("spotify").reset();
    }

    private static PlaybackConfig config(String refreshToken) {
        return PlaybackConfig.builder().spotifyRefreshToken(refreshToken).build();
    }

    @Test
    void aTransientFailureIsRetriedAndTheCallRecovers() {
        server.expect(ExpectedCount.once(), requestTo(VOLUME_URL)).andExpect(method(HttpMethod.PUT))
                .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
        server.expect(ExpectedCount.once(), requestTo(VOLUME_URL)).andExpect(method(HttpMethod.PUT))
                .andRespond(withStatus(HttpStatus.NO_CONTENT));

        assertThatNoException().isThrownBy(
                () -> spotify.setVolume(List.of("speaker-1"), 40, config("refresh-recovers")));

        server.verify();
    }

    @Test
    void aPersistentFailureStopsAfterTheConfiguredThreeAttempts() {
        server.expect(ExpectedCount.times(3), requestTo(VOLUME_URL)).andExpect(method(HttpMethod.PUT))
                .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));

        assertThatThrownBy(() -> spotify.setVolume(List.of("speaker-1"), 40, config("refresh-exhausts")))
                .isInstanceOf(HttpServerErrorException.class);

        server.verify();
    }
}
