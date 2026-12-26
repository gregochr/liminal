package org.gregochr.liminal;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The login throttle against headers a caller writes, over a real connection and through the forwarded-header filter
 * that production runs. The test's own connection, from 127.0.0.1, stands for the tunnel or for somebody else.
 */
class LoginThrottleAddressIT {

    private static final String FORWARDING = "server.request.header.forwarded.strategy=framework";

    /** The statuses of this many wrong passwords, each for a name of its own so that only the address is counted. */
    private static List<Integer> guesses(int port, String run, int many, Headers headers)
            throws IOException, InterruptedException {
        List<Integer> statuses = new ArrayList<>();
        try (HttpClient client = HttpClient.newHttpClient()) {
            for (int i = 0; i < many; i++) {
                HttpRequest.Builder request = HttpRequest
                    .newBuilder(URI.create("http://127.0.0.1:" + port + "/api/auth/login"))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(
                        "{\"username\":\"" + run + i + "\",\"password\":\"wrong\"}"));
                headers.add(request, i);
                statuses.add(client.send(request.build(), HttpResponse.BodyHandlers.discarding()).statusCode());
            }
        }
        return statuses;
    }

    private interface Headers {
        void add(HttpRequest.Builder request, int attempt);
    }

    /** What a remote caller can write, another value each time. */
    private static void forged(HttpRequest.Builder request, int attempt) {
        request.header("X-Forwarded-For", "198.51.100." + attempt);
        request.header("Forwarded", "for=192.0.2." + attempt);
    }

    @Nested
    @SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {FORWARDING, "liminal.tunnel.host=127.0.0.1"})
    @ActiveProfiles("test")
    class ThroughTheTunnel {

        @LocalServerPort private int port;

        @Test
        void aCallerIsHeldToWhatCloudflareSawWhateverElseItWrites() throws Exception {
            List<Integer> statuses = guesses(port, "one", 12, (request, i) -> {
                forged(request, i);
                request.header("CF-Connecting-IP", "203.0.113.20");
            });

            assertThat(statuses.subList(0, 10)).containsOnly(401);
            assertThat(statuses.subList(10, 12)).containsOnly(429);
            // Somebody else is not locked out by it.
            assertThat(guesses(port, "two", 1, (request, i) -> request.header("CF-Connecting-IP", "203.0.113.21")))
                .containsExactly(401);
        }
    }

    @Nested
    @SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {FORWARDING, "liminal.tunnel.host=192.0.2.200"})
    @ActiveProfiles("test")
    class PastTheTunnel {

        @LocalServerPort private int port;

        @Test
        void noHeaderMovesACallerToAnotherAddress() throws Exception {
            List<Integer> statuses = guesses(port, "three", 12, (request, i) -> {
                forged(request, i);
                request.header("CF-Connecting-IP", "203.0.113." + (30 + i));
            });

            assertThat(statuses.subList(0, 10)).containsOnly(401);
            assertThat(statuses.subList(10, 12)).containsOnly(429);
        }
    }
}
