package org.gregochr.liminal.service;

import org.gregochr.sonos.LiminalSonosClientFactory;
import org.gregochr.sonos.SonosClient;
import org.gregochr.sonos.model.SonosClientConfig;
import org.gregochr.sonos.model.SonosCredentials;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.client.ClientHttpRequest;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestTemplate;

import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Proves the vendored {@code sonos-java-client} jar can still <em>link</em> against the Spring
 * Framework on our classpath, by driving the real {@link SonosClient} to the point of opening
 * a socket.
 *
 * <p><strong>Why this exists.</strong> Every other Sonos test mocks {@code SonosClient}, so a
 * Spring upgrade that breaks the library's bytecode passes the whole suite. That is exactly how
 * Spring Boot 4 / Spring Framework 7 shipped: the 0.1.1 jar was compiled against Spring 6 and
 * calls {@code HttpEntity.<init>(MultiValueMap)} passing an {@code HttpHeaders}. Spring 7
 * removed {@code HttpHeaders implements MultiValueMap}, so every call died with
 * {@code IncompatibleClassChangeError} before reaching the network - and Sonos is the only
 * playback path this app has ever had working.
 *
 * <p>The target is {@code 127.0.0.1:1}, which refuses connections immediately: no external
 * network, no Docker, no Spring context. The assertion that matters is the negative one - the
 * failure must be a plain connection failure, never a {@link LinkageError} (which covers
 * {@code IncompatibleClassChangeError}, {@code NoSuchMethodError} and
 * {@code NoClassDefFoundError}). If this test fails on a dependency bump, do not loosen it:
 * the bump has broken the Sonos client, and the alarm will not play.
 *
 * <p>{@code SonosClient} hard-codes {@code api.sonos.com} / {@code api.ws.sonos.com}, so the
 * {@link RestTemplate} handed to it rewrites every request's authority to the dead port. The
 * request-building code the library runs before that point - headers, entities, exchange
 * calls - is the code that has to link.
 */
class SonosClientLinkageIT {

    private static final SonosCredentials CREDENTIALS =
            new SonosCredentials("not-a-real-refresh-token", "Sonos_household");
    private static final List<String> DEVICES = List.of("RINCON_TEST01400");

    private SonosClient client;

    @BeforeEach
    void realClientPointedAtARefusedPort() {
        SimpleClientHttpRequestFactory toDeadPort = new SimpleClientHttpRequestFactory() {
            @Override
            public ClientHttpRequest createRequest(URI uri, HttpMethod method) throws IOException {
                URI refused = URI.create("http://127.0.0.1:1" + uri.getRawPath());
                return super.createRequest(refused, method);
            }
        };
        toDeadPort.setConnectTimeout(2_000);
        toDeadPort.setReadTimeout(2_000);

        SonosClientConfig config = new SonosClientConfig(
                "test-client-id", "test-client-secret",
                "http://localhost/callback", "http://localhost");
        client = LiminalSonosClientFactory.withRestTemplate(config, new RestTemplate(toDeadPort));
    }

    @Test
    void isPlayingReachesTheNetwork() {
        assertReachesNetwork(() -> client.isPlaying(DEVICES, CREDENTIALS));
    }

    @Test
    void getVolumeReachesTheNetwork() {
        assertReachesNetwork(() -> client.getVolume(DEVICES, CREDENTIALS));
    }

    @Test
    void pauseReachesTheNetwork() {
        assertReachesNetwork(() -> client.pause(DEVICES, CREDENTIALS));
    }

    @Test
    void getDevicesReachesTheNetwork() {
        assertReachesNetwork(() -> client.getDevices(CREDENTIALS));
    }

    @Test
    void setVolumeReachesTheNetwork() {
        assertReachesNetwork(() -> client.setVolume(DEVICES, 20, CREDENTIALS));
    }

    @Test
    void startStreamReachesTheNetwork() {
        assertReachesNetwork(
                () -> client.startStream("https://example.invalid/stream", DEVICES, CREDENTIALS));
    }

    private static void assertReachesNetwork(Runnable call) {
        assertThatThrownBy(call::run)
                .as("the call must fail at the socket, not before it")
                // The core assertion. Anything in this family means the jar does not link
                // against the Spring Framework on the classpath.
                .isNotInstanceOf(LinkageError.class)
                .satisfies(t -> {
                    assertThat(t).as("an Error escaped the client: %s", t).isNotInstanceOf(Error.class);
                    // Stronger: somewhere in the cause chain there must be a genuine
                    // connection failure, proving a socket was actually attempted.
                    assertThat(causeChain(t))
                            .as("expected a connection-refused failure in the cause chain of %s", t)
                            .anyMatch(c -> c instanceof ConnectException);
                });
    }

    private static List<Throwable> causeChain(Throwable t) {
        List<Throwable> chain = new ArrayList<>();
        for (Throwable c = t; c != null && !chain.contains(c); c = c.getCause()) {
            chain.add(c);
        }
        return chain;
    }
}
