package org.gregochr.liminal.service.alarm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.gregochr.liminal.homecontrol.HomeControlHue;
import org.gregochr.liminal.homecontrol.HomeControlSonos;
import org.gregochr.liminal.support.FakeEngineConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A change to an alarm reaches a screen that is already open: the {@code state} event's mark moves, and the list read
 * again shows the change.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "spring.datasource.url=jdbc:h2:mem:liminal-alarm-list;DB_CLOSE_DELAY=-1",
    "home-control.sonos-url=http://127.0.0.1:1", "home-control.hue-url=http://127.0.0.1:1"})
@ActiveProfiles("test")
@Import(FakeEngineConfig.class)
class AlarmListLiveIT {

    private final ObjectMapper json = new ObjectMapper();
    private final HttpClient http = HttpClient.newHttpClient();

    @LocalServerPort private int port;
    @Autowired private FiringLedger ledger;
    @Autowired private ScheduleCheck check;
    @MockitoBean private HomeControlSonos sonos;
    @MockitoBean private HomeControlHue hue;

    private String token;
    private BufferedReader events;

    @BeforeEach
    void signUpAndOpenTheStream() throws Exception {
        String name = "u" + UUID.randomUUID().toString().substring(0, 8);
        token = call("POST", "/api/auth/register",
            "{\"username\":\"" + name + "\",\"displayName\":\"A\",\"password\":\"a-long-password\"}")
            .get("token").asText();
        String ticket = call("POST", "/api/events/ticket", null).get("ticket").asText();
        HttpResponse<InputStream> stream = http.send(
            HttpRequest.newBuilder(uri("/api/events?ticket=" + ticket)).build(),
            HttpResponse.BodyHandlers.ofInputStream());
        events = new BufferedReader(new InputStreamReader(stream.body(), StandardCharsets.UTF_8));
    }

    @AfterEach
    void close() throws IOException {
        events.close();
    }

    private URI uri(String path) {
        return URI.create("http://127.0.0.1:" + port + path);
    }

    private JsonNode call(String method, String path, String body) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(uri(path)).header("Content-Type", "application/json")
            .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body));
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        HttpResponse<String> response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(response.body()).isLessThan(300);
        return json.readTree(response.body().isEmpty() ? "null" : response.body());
    }

    /** The mark in the next {@code state} event whose mark is not this one. */
    private String markAfter(String before) throws Exception {
        return CompletableFuture.supplyAsync(() -> {
            try {
                for (String line = events.readLine(); line != null; line = events.readLine()) {
                    if (line.startsWith("data:")) {
                        JsonNode mark = json.readTree(line.substring(5)).get("alarms");
                        if (mark != null && !mark.isNull() && !mark.asText().equals(before)) {
                            return mark.asText();
                        }
                    }
                }
                throw new IllegalStateException("The stream ended");
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }).get(10, TimeUnit.SECONDS);
    }

    private static String oneOff(LocalDate date, String time) {
        return "{\"alarmType\":\"ONE_OFF\",\"date\":\"" + date + "\",\"wakeTime\":\"" + time
            + "\",\"startVolume\":5,\"targetVolume\":30,\"rampDurationMinutes\":10}";
    }

    @Test
    void everyChangeMadeElsewhereMovesTheMark() throws Exception {
        LocalDate date = LocalDate.now().plusYears(1);
        String mark = markAfter(null);

        long id = call("POST", "/api/alarms", oneOff(date, "07:00")).get("id").asLong();
        mark = markAfter(mark);
        call("PUT", "/api/alarms/" + id, oneOff(date, "07:30"));
        mark = markAfter(mark);
        call("PATCH", "/api/alarms/" + id + "/enabled", "{\"enabled\":false}");
        mark = markAfter(mark);
        call("PATCH", "/api/alarms/" + id + "/enabled", "{\"enabled\":true}");
        mark = markAfter(mark);
        call("DELETE", "/api/alarms/" + id, null);

        assertThat(markAfter(mark)).isNotEqualTo(mark);
        assertThat(call("GET", "/api/alarms", null)).isEmpty();
    }

    @Test
    void aOneOffSwitchedOffLateByTheScheduleCheckMovesTheMark() throws Exception {
        String mark = markAfter(null);
        LocalDate date = LocalDate.now().plusYears(1);
        long id = call("POST", "/api/alarms", oneOff(date, "07:00")).get("id").asLong();
        mark = markAfter(mark);

        // As a firing leaves it when the database would not take the switch-off: owed, for a time since its own.
        ledger.owe(id, Instant.now().plusSeconds(3L * 365 * 24 * 3600));
        check.run();

        markAfter(mark);
        assertThat(call("GET", "/api/alarms", null).get(0).get("enabled").asBoolean()).isFalse();
    }
}
