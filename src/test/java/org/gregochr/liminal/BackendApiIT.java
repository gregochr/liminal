package org.gregochr.liminal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.gregochr.liminal.homecontrol.HomeControlHue;
import org.gregochr.liminal.homecontrol.HomeControlSonos;
import org.gregochr.liminal.service.engine.EngineNews;
import org.gregochr.liminal.service.engine.SessionPhase;
import org.gregochr.liminal.support.Catalogues;
import org.gregochr.liminal.support.FakeEngine;
import org.gregochr.liminal.support.FakeEngineConfig;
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
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

/** The API as the screens call it, over HTTP, with the engine and the two services stood in for. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "spring.datasource.url=jdbc:h2:mem:liminal-api;DB_CLOSE_DELAY=-1",
    "home-control.sonos-url=http://127.0.0.1:1", "home-control.hue-url=http://127.0.0.1:1",
    "liminal.push.allowed-hosts=push.example.test"})
@ActiveProfiles("test")
@Import(FakeEngineConfig.class)
class BackendApiIT {

    private final ObjectMapper json = new ObjectMapper();
    private final HttpClient http = HttpClient.newHttpClient();

    @LocalServerPort private int port;
    @Autowired private FakeEngine engine;
    @Autowired private EngineNews news;
    @MockitoBean private HomeControlSonos sonos;
    @MockitoBean private HomeControlHue hue;

    private String token;
    private long userId;

    @BeforeEach
    void signUp() throws Exception {
        engine.sessions.clear();
        engine.calls.clear();
        when(sonos.catalogue()).thenReturn(Optional.of(Catalogues.sonos()));
        when(hue.catalogue()).thenReturn(Optional.of(Catalogues.hue()));
        token = register();
        userId = body(call("GET", "/api/users/me", null)).get("id").asLong();
    }

    private String register() throws Exception {
        String name = "u" + UUID.randomUUID().toString().substring(0, 8);
        token = null;
        return body(call("POST", "/api/auth/register",
            "{\"username\":\"" + name + "\",\"displayName\":\"A\",\"password\":\"a-long-password\"}"))
            .get("token").asText();
    }

    private HttpRequest.Builder request(String path) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
            .header("Content-Type", "application/json");
        if (token != null) {
            builder.header("Authorization", "Bearer " + token);
        }
        return builder;
    }

    private HttpResponse<String> call(String method, String path, String body) throws Exception {
        return http.send(request(path).method(method,
            body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body)).build(),
            HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode body(HttpResponse<String> response) throws IOException {
        return json.readTree(response.body());
    }

    private void expect(HttpResponse<String> response, int status, String expected) throws IOException {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        if (expected != null) {
            assertThat(body(response)).isEqualTo(json.readTree(expected.replace('\'', '"')));
        }
    }

    private static final String CONFIG = "{\"sonosEnabled\":true,\"sonosRooms\":[{\"key\":\"atrium\"}],"
        + "\"wakeFavourite\":{\"key\":\"birdsong\"},\"sleepFavourite\":{\"key\":\"rainfall\"},\"sleepMinutes\":20,"
        + "\"sleepCurve\":\"linear\",\"hueEnabled\":false,\"hueGroups\":[]}";

    private static final String VOLUMES = "\"startVolume\":5,\"targetVolume\":30,\"rampDurationMinutes\":10";

    private long alarm() throws Exception {
        HttpResponse<String> created = call("POST", "/api/alarms", "{\"alarmType\":\"ONE_OFF\",\"date\":\""
            + LocalDate.now().plusYears(1) + "\",\"wakeTime\":\"07:00\"," + VOLUMES + "}");
        expect(created, 201, null);
        return body(created).get("id").asLong();
    }

    @Test
    void settingsAreReadAndSavedInTheAgreedShapes() throws Exception {
        expect(call("GET", "/api/config", null), 200, "{'sonosEnabled':true,'sonosRooms':[],'wakeFavourite':null,"
            + "'sleepFavourite':null,'sleepMinutes':35,'sleepCurve':'logarithmic','hueEnabled':false,'hueGroups':[]}");
        expect(call("PUT", "/api/config", CONFIG), 200, "{'sonosEnabled':true,'sonosRooms':[{'key':'atrium',"
            + "'name':'Atrium'}],'wakeFavourite':{'key':'birdsong','name':'Birdsong FM'},'sleepFavourite':"
            + "{'key':'rainfall','name':'Rainfall FM'},'sleepMinutes':20,'sleepCurve':'linear','hueEnabled':false,"
            + "'hueGroups':[]}");
        expect(call("PUT", "/api/config", CONFIG.replace("20", "200")), 400,
            "{'error':'Please check what you entered.','fields':{'sleepMinutes':'Choose between 5 and 90 minutes.'}}");
        expect(call("PUT", "/api/config", "nonsense"), 400, "{'error':'That request could not be read.'}");
        when(sonos.catalogue()).thenReturn(Optional.empty());
        assertThat(call("PUT", "/api/config", CONFIG.replace("atrium", "gallery")).statusCode()).isEqualTo(503);
    }

    @Test
    void theCatalogueIsAlwaysAnswered() throws Exception {
        when(sonos.catalogue()).thenReturn(Optional.empty());

        JsonNode catalogue = body(call("GET", "/api/catalogue", null));

        assertThat(catalogue.at("/sonos/available").asBoolean()).isFalse();
        assertThat(catalogue.at("/sonos/rooms").isEmpty()).isTrue();
        assertThat(catalogue.at("/hue/zones/0/rooms/0").asText()).isEqualTo("rooms/atrium");
    }

    @Test
    void alertsAreSubscribedTestedAndForgotten() throws Exception {
        expect(call("GET", "/api/notifications/key", null), 200, "{'key':null}");
        String endpoint = "https://push.example.test/abc";
        expect(call("POST", "/api/notifications/subscribe", "{\"endpoint\":\"" + endpoint
            + "\",\"expirationTime\":null,\"keys\":{\"p256dh\":\"a\",\"auth\":\"b\"}}"), 201, null);
        expect(call("POST", "/api/notifications/subscribe", "{\"endpoint\":\"http://plain\"}"), 400, null);
        expect(call("POST", "/api/notifications/test", null), 200, "{'devices':0}");
        expect(call("DELETE", "/api/notifications/subscribe", "{\"endpoint\":\"" + endpoint + "\"}"), 204, null);
        expect(call("DELETE", "/api/notifications/subscribe", "{\"endpoint\":\"" + endpoint + "\"}"), 204, null);
        expect(call("DELETE", "/api/notifications/subscribe", "{}"), 400, null);
    }

    @Test
    void aSleepIsStartedAndStopped() throws Exception {
        expect(call("POST", "/api/sleep/start", null), 409,
            "{'error':'Choose a room and a sleep favourite in Settings.'}");
        call("PUT", "/api/config", CONFIG);

        expect(call("POST", "/api/sleep/start", null), 202, null);
        expect(call("POST", "/api/sleep/stop", null), 200, "{'outcome':'QUIET'}");

        assertThat(engine.sleeps).isNotEmpty();
    }

    @Test
    void alarmsAreSwitchedSnoozedStoppedAndDeleted() throws Exception {
        long id = alarm();
        String path = "/api/alarms/" + id;
        expect(call("POST", path + "/snooze", null), 409, null);
        engine.sessions.put(userId, List.of(FakeEngine.wake(id, SessionPhase.RUNNING)));

        JsonNode snooze = body(call("POST", path + "/snooze", null));
        assertThat(snooze.get("alarmId").asLong()).isEqualTo(id);
        assertThat(snooze.get("restartAt").asText()).endsWith("Z");
        expect(call("POST", path + "/snooze", null), 409, "{'error':'This alarm is already snoozed.'}");
        expect(call("DELETE", path + "/snooze", null), 204, null);
        expect(call("POST", path + "/stop", null), 200, "{'outcome':'QUIET'}");
        expect(call("PATCH", path + "/enabled", "{\"enabled\":false}"), 200, null);
        expect(call("PATCH", path + "/enabled", "{}"), 400, null);
        expect(call("GET", "/api/alarms", null), 200, null);
        assertThat(body(call("GET", "/api/alarms", null)).get(0).get("enabled").asBoolean()).isFalse();
        String weekly = "{\"alarmType\":\"RECURRING\",\"wakeTime\":\"07:00\"," + VOLUMES + ",\"days\":";
        expect(call("PUT", path, weekly + "[]}"), 400, null);
        expect(call("PUT", path, weekly + "[\"MONDAY\"]}"), 200, null);
        assertThat(body(call("GET", "/api/alarms", null)).get(0).get("days").get(0).asText()).isEqualTo("MONDAY");

        String mine = token;
        token = register();
        expect(call("DELETE", path, null), 404, "{'error':'There is no such alarm.'}");
        token = mine;
        expect(call("DELETE", path, null), 204, null);
        // Still waking, as far as the engine knows: the stop says what it did.
        expect(call("POST", path + "/stop", null), 200, "{'outcome':'QUIET'}");
        engine.sessions.clear();
        expect(call("POST", path + "/stop", null), 404, null);
    }

    @Test
    void anAlarmBodyIsTakenForWhatAPersonMayChooseAndNothingElse() throws Exception {
        String weekly = "{'alarmType':'RECURRING','days':['MONDAY'],'wakeTime':'07:00'," + VOLUMES.replace('"', '\'');
        String claims = ",'enabled':null,'id':999999,'user':{'id':1},'stoppedAt':'2026-01-01T00:00:00Z','extra':1}";

        HttpResponse<String> created = call("POST", "/api/alarms", (weekly + claims).replace('\'', '"'));

        expect(created, 201, null);
        long id = body(created).get("id").asLong();
        assertThat(id).isNotEqualTo(999999);
        String saved = "{'id':" + id + ",'alarmType':'RECURRING','days':['MONDAY'],'date':null,'wakeTime':'07:00:00',"
            + "'startVolume':5,'targetVolume':30,'rampDurationMinutes':10,'enabled':true}";
        expect(created, 201, saved);
        String path = "/api/alarms/" + id;
        expect(call("PATCH", path + "/enabled", "{\"enabled\":false}"), 200, null);
        expect(call("PUT", path, (weekly + claims).replace('\'', '"')), 200, saved);
        expect(call("PATCH", path + "/enabled", "{\"enabled\":false}"), 200, null);
        expect(call("PUT", path, (weekly + "}").replace('\'', '"')), 200, saved);
        expect(call("PUT", path, (weekly + ",'enabled':false}").replace('\'', '"')), 200,
            saved.replace("'enabled':true", "'enabled':false"));
        expect(call("POST", "/api/alarms", ("{'wakeTime':'07:00'," + VOLUMES.replace('"', '\'') + "}")
            .replace('\'', '"')), 400,
            "{'error':'Please check what you entered.','fields':{'alarmType':'Choose recurring or one-off.'}}");
    }

    @Test
    void whatWasRemovedIsGone() throws Exception {
        for (String path : List.of("/api/sleep/active", "/api/alarms/active", "/api/config/devices")) {
            assertThat(call("GET", path, null).statusCode()).as(path).isIn(404, 405);
        }
    }

    private static String next(BufferedReader reader, String prefix) throws Exception {
        return CompletableFuture.supplyAsync(() -> {
            try {
                String line = reader.readLine();
                while (line != null && !line.startsWith(prefix)) {
                    line = reader.readLine();
                }
                return line;
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        }).get(10, TimeUnit.SECONDS);
    }

    @Test
    void theEventStreamSendsThePictureAndThenFailures() throws Exception {
        engine.sessions.put(userId, List.of(FakeEngine.sleep(SessionPhase.RUNNING)));
        String ticket = body(call("POST", "/api/events/ticket", null)).get("ticket").asText();
        token = null;
        HttpResponse<InputStream> stream = http.send(request("/api/events?ticket=" + ticket).GET().build(),
            HttpResponse.BodyHandlers.ofInputStream());
        assertThat(stream.statusCode()).isEqualTo(200);
        assertThat(stream.headers().firstValue("X-Accel-Buffering")).contains("no");

        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(stream.body(), StandardCharsets.UTF_8))) {
            assertThat(next(reader, "event:")).isEqualTo("event:state");
            JsonNode state = json.readTree(next(reader, "data:").substring(5));
            assertThat(state.at("/sleep/phase").asText()).isEqualTo("RUNNING");
            assertThat(state.at("/sleep/startAt").isNull()).isTrue();
            assertThat(state.get("wakes").isEmpty()).isTrue();

            news.wakeFailed(userId, 3, "No music");

            assertThat(next(reader, "event:wake")).isEqualTo("event:wake:failed");
        }
    }
}
