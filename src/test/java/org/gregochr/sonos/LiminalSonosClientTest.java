package org.gregochr.sonos;

import org.gregochr.sonos.model.SonosClientConfig;
import org.gregochr.sonos.model.SonosCredentials;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * The point of {@link LiminalSonosClient} is that a failed read is distinguishable from an
 * answer. These tests drive it over real HTTP semantics (a bound {@code RestTemplate}).
 */
class LiminalSonosClientTest {

    private static final String API = "https://api.ws.sonos.com/control/api/v1";
    private static final String GROUPS_URL = API + "/households/hh-77/groups";
    private static final String PLAYBACK_URL = API + "/groups/group-9/playback";
    private static final String VOLUME_URL = API + "/groups/group-9/groupVolume";

    private static final List<String> DEVICES = List.of("player-3");
    // Refresh token, household id: distinct values so a swapped argument cannot pass
    private static final SonosCredentials CREDENTIALS = new SonosCredentials("refresh-abc", "hh-77");

    private MockRestServiceServer server;
    private LiminalSonosClient client;

    @BeforeEach
    void setUp() {
        RestTemplate restTemplate = new RestTemplate();
        server = MockRestServiceServer.bindTo(restTemplate).ignoreExpectOrder(true).build();
        client = LiminalSonosClientFactory.withRestTemplate(
                new SonosClientConfig("client-id", "client-secret", "https://example.test/cb", ""), restTemplate);

        // The library resolves the token and the group over HTTP before any status read
        server.expect(requestTo("https://api.sonos.com/login/v3/oauth/access"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess("{\"access_token\":\"access-xyz\",\"expires_in\":3600}",
                        MediaType.APPLICATION_JSON));
        server.expect(ExpectedCount.manyTimes(), requestTo(GROUPS_URL))
                .andExpect(header("Authorization", "Bearer access-xyz"))
                .andRespond(withSuccess("{\"groups\":[{\"id\":\"group-9\",\"name\":\"Bedroom\","
                        + "\"playerIds\":[\"player-3\"]}]}", MediaType.APPLICATION_JSON));
    }

    // -- isPlayingOrThrow --

    @Test
    void isPlayingOrThrow_trueWhenPlaying() {
        respondToPlayback("PLAYBACK_STATE_PLAYING");

        assertThat(client.isPlayingOrThrow(DEVICES, CREDENTIALS)).isTrue();
    }

    @Test
    void isPlayingOrThrow_trueWhenBuffering() {
        respondToPlayback("PLAYBACK_STATE_BUFFERING");

        assertThat(client.isPlayingOrThrow(DEVICES, CREDENTIALS)).isTrue();
    }

    @Test
    void isPlayingOrThrow_falseWhenPaused() {
        respondToPlayback("PLAYBACK_STATE_PAUSED");

        assertThat(client.isPlayingOrThrow(DEVICES, CREDENTIALS)).isFalse();
    }

    @Test
    void isPlayingOrThrow_falseWhenIdle() {
        respondToPlayback("PLAYBACK_STATE_IDLE");

        assertThat(client.isPlayingOrThrow(DEVICES, CREDENTIALS)).isFalse();
    }

    @Test
    void isPlayingOrThrow_throwsWhenSonosAnswersWithAServerError() {
        server.expect(requestTo(PLAYBACK_URL)).andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));

        assertThatThrownBy(() -> client.isPlayingOrThrow(DEVICES, CREDENTIALS))
                .isInstanceOf(HttpServerErrorException.ServiceUnavailable.class);
    }

    @Test
    void isPlayingOrThrow_throwsWhenSonosIsUnreachable() {
        server.expect(requestTo(PLAYBACK_URL)).andRespond(request -> {
            throw new java.io.IOException("connection reset");
        });

        assertThatThrownBy(() -> client.isPlayingOrThrow(DEVICES, CREDENTIALS))
                .isInstanceOf(RestClientException.class);
    }

    @Test
    void isPlayingOrThrow_throwsWhenTheBodyIsEmpty() {
        server.expect(requestTo(PLAYBACK_URL)).andRespond(withSuccess());

        assertThatThrownBy(() -> client.isPlayingOrThrow(DEVICES, CREDENTIALS))
                .isInstanceOf(SonosReadException.class);
    }

    @Test
    void isPlayingOrThrow_throwsWhenTheBodyCarriesNoPlaybackState() {
        server.expect(requestTo(PLAYBACK_URL)).andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.isPlayingOrThrow(DEVICES, CREDENTIALS))
                .isInstanceOf(SonosReadException.class)
                .hasMessageContaining("playbackState");
    }

    @Test
    void isPlayingOrThrow_falseWhenNoGroupMatchesTheDevices() {
        // A successful answer ("none of your devices is a group, so nothing is playing"), not a
        // failure — same as the library. No playback request is made.
        assertThat(client.isPlayingOrThrow(List.of("player-unknown"), CREDENTIALS)).isFalse();
    }

    // -- getVolumeOrThrow --

    @Test
    void getVolumeOrThrow_returnsTheGroupVolume() {
        server.expect(requestTo(VOLUME_URL)).andRespond(
                withSuccess("{\"volume\":37,\"muted\":false}", MediaType.APPLICATION_JSON));

        assertThat(client.getVolumeOrThrow(DEVICES, CREDENTIALS)).isEqualTo(37);
    }

    @Test
    void getVolumeOrThrow_returnsZeroForAGenuinelySilentGroup() {
        server.expect(requestTo(VOLUME_URL)).andRespond(
                withSuccess("{\"volume\":0,\"muted\":false}", MediaType.APPLICATION_JSON));

        assertThat(client.getVolumeOrThrow(DEVICES, CREDENTIALS)).isZero();
    }

    @Test
    void getVolumeOrThrow_throwsWhenSonosAnswersWithAServerError() {
        server.expect(requestTo(VOLUME_URL)).andRespond(withStatus(HttpStatus.BAD_GATEWAY));

        assertThatThrownBy(() -> client.getVolumeOrThrow(DEVICES, CREDENTIALS))
                .isInstanceOf(HttpServerErrorException.BadGateway.class);
    }

    @Test
    void getVolumeOrThrow_throwsWhenTheBodyCarriesNoVolume() {
        server.expect(requestTo(VOLUME_URL)).andRespond(withSuccess("{\"muted\":true}", MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.getVolumeOrThrow(DEVICES, CREDENTIALS))
                .isInstanceOf(SonosReadException.class)
                .hasMessageContaining("volume");
    }

    private void respondToPlayback(String playbackState) {
        server.expect(requestTo(PLAYBACK_URL)).andRespond(withSuccess(
                "{\"playbackState\":\"" + playbackState + "\"}", MediaType.APPLICATION_JSON));
    }
}
