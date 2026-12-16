package org.gregochr.liminal.scheduler;

import org.gregochr.sonos.SonosClient;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.client.RestTemplate;

import java.io.IOException;
import java.lang.reflect.Field;
import java.net.ServerSocket;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/**
 * Proves Sonos HTTP calls cannot hang, by making one hang.
 *
 * <p>Asserting on configuration — a bean exists, a request factory is of some type, a field
 * holds some number — turned out to be the wrong shape for this. Spring Boot 4 swapped the
 * default request factory to {@code JdkClientHttpRequestFactory}, and a test pinned to
 * {@code SimpleClientHttpRequestFactory} would have failed while the timeouts were perfectly
 * fine. Worse, the reverse is possible too: the right factory type with no timeouts set.
 *
 * <p>So this tests the property that actually matters. It opens a socket that accepts the
 * connection and then never replies — the exact shape of the failure that motivated this fix,
 * a TCP black-hole rather than a refused connection — and asserts the call gives up.
 *
 * <p>The default {@code new RestTemplate()} that sonos-java-client builds internally would
 * block here forever, taking a Quartz worker thread with it. At 07:00 that means the alarm
 * neither plays nor fails, so nothing retries and, since defect #2, nothing notifies either.
 * The circuit breaker cannot help: slow-call detection only records calls that return.
 */
@SpringBootTest
@ActiveProfiles("test")
class SonosClientTimeoutIT {

    /** Generous: the configured read timeout is 10s. This only needs to prove "not forever". */
    private static final Duration MUST_FAIL_WITHIN = Duration.ofSeconds(25);

    @Autowired private SonosClient sonosClient;

    @Test
    void sonosHttpCallsFailFastAgainstABlackHoleRatherThanHanging() throws Exception {
        RestTemplate restTemplate = extractRestTemplate(sonosClient);
        assertThat(restTemplate)
                .as("SonosClient must hold our RestTemplate, not the library's untimed default")
                .isNotNull();

        try (ServerSocket blackHole = new ServerSocket(0)) {
            // Accept the connection but never respond, so this exercises the READ timeout.
            // A backlog-only socket would test connect behaviour instead, which is the
            // easier case and not the one that bit us.
            Thread accepter = new Thread(() -> {
                try {
                    blackHole.accept();
                    Thread.sleep(MUST_FAIL_WITHIN.toMillis() * 2);
                } catch (IOException | InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            });
            accepter.setDaemon(true);
            accepter.start();

            String url = "http://127.0.0.1:" + blackHole.getLocalPort() + "/hangs-forever";

            // assertTimeoutPreemptively, not a stopwatch after the fact. Without the timeout
            // configuration this call never returns, so a plain assertion would leave the
            // test hanging until the CI job itself timed out — a 25-minute red build with no
            // useful message. Preemptive abort turns "the fix is missing" into a fast,
            // legible failure.
            assertTimeoutPreemptively(MUST_FAIL_WITHIN,
                    () -> assertThatThrownBy(() -> restTemplate.getForObject(url, String.class))
                            .as("a black-holed call must fail, not block indefinitely")
                            .isInstanceOf(Exception.class),
                    "Sonos HTTP call did not give up within " + MUST_FAIL_WITHIN
                            + " — the client has no read timeout and would hang a Quartz "
                            + "worker thread at alarm time");
        }
    }

    /**
     * {@code SonosClient} exposes no accessor for its {@code RestTemplate}, which is precisely
     * why the timeouts could be silently wrong. A rename fails this loudly rather than
     * letting a green build hide an untimed client on the wake path.
     */
    private static RestTemplate extractRestTemplate(SonosClient client) throws Exception {
        for (Field f : SonosClient.class.getDeclaredFields()) {
            if (RestTemplate.class.isAssignableFrom(f.getType())) {
                f.setAccessible(true);
                return (RestTemplate) f.get(client);
            }
        }
        throw new AssertionError("SonosClient no longer holds a RestTemplate field — "
                + "this test needs updating, and the timeout wiring needs re-checking");
    }
}
