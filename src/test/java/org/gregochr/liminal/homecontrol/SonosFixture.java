package org.gregochr.liminal.homecontrol;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.time.Duration;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;

/** A Sonos client against a fake service. */
abstract class SonosFixture {

    static final String ID = "00000000-0000-4000-8000-000000000042";

    static final String DONE = "{\"commandId\":\"" + ID + "\",\"status\":\"succeeded\"}";

    static final Map<String, String> APPLIED = Map.of("Preference-Applied", "wait",
        "Content-Type", "application/json");
    static final Timeouts SHORT = new Timeouts(Duration.ofSeconds(2), Duration.ofMillis(400));

    FakeService service;

    HomeControlSonos sonos;

    @BeforeEach
    void start() throws IOException {
        service = new FakeService();
        sonos = new HomeControlSonos(service.url());
    }

    @AfterEach
    void stop() {
        service.close();
    }

    void done(String method, String path) {
        service.answer(method, path, 200, APPLIED, DONE);
    }

    void assertCommandHeaders(FakeService.Sent sent) {
        assertThat(sent.header("X-Client-Id")).isEqualTo("liminal");
        assertThat(sent.header("Prefer")).isEqualTo("wait=10");
    }

    static String padded(String json, int length) {
        return json + " ".repeat(length - json.length());
    }
}
