package org.gregochr.liminal;

import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.env.EnumerablePropertySource;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What production's {@code server} settings do with the headers a proxy, or a caller, writes. They are read from the
 * file that is shipped, so that a setting that stops being heard shows here.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = "spring.datasource.url=jdbc:h2:mem:liminal-forwarded;DB_CLOSE_DELAY=-1")
@ActiveProfiles("test")
class ForwardedHeadersIT {

    @LocalServerPort private int port;

    @DynamicPropertySource
    static void productionServerSettings(DynamicPropertyRegistry registry) throws IOException {
        for (PropertySource<?> source : new YamlPropertySourceLoader()
                .load("production", new ClassPathResource("application-prod.yml"))) {
            EnumerablePropertySource<?> settings = (EnumerablePropertySource<?>) source;
            for (String name : settings.getPropertyNames()) {
                if (name.startsWith("server.")) {
                    Object value = settings.getProperty(name);
                    registry.add(name, () -> value);
                }
            }
        }
    }

    private HttpResponse<String> get(String... headers) throws Exception {
        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpRequest.Builder request = HttpRequest
                .newBuilder(URI.create("http://127.0.0.1:" + port + "/nothing-here"));
            for (int i = 0; i < headers.length; i += 2) {
                request.header(headers[i], headers[i + 1]);
            }
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    @Test
    void aRequestTheTunnelReceivedOverHttpsIsSeenAsHttps() throws Exception {
        assertThat(get().headers().firstValue("Strict-Transport-Security")).isEmpty();
        assertThat(get("X-Forwarded-Proto", "https").headers().firstValue("Strict-Transport-Security"))
            .contains("max-age=31536000 ; includeSubDomains");
    }

    @Test
    void aForwardedPrefixIsNotHeard() throws Exception {
        // Before Spring Boot 4.2 it was put before the path. Nothing in front of the app writes X-Forwarded-Prefix, so
        // only a caller could.
        assertThat(get("X-Forwarded-Prefix", "/pre").body()).contains("\"path\":\"/nothing-here\"");
    }

    @Test
    void theForwardedHeaderOfRfc7239IsNotHeard() throws Exception {
        // Before Spring Boot 4.2 it was. The tunnel writes the X-Forwarded headers only, so a Forwarded header is a
        // caller's own.
        assertThat(get("Forwarded", "proto=https").headers().firstValue("Strict-Transport-Security")).isEmpty();
    }
}
