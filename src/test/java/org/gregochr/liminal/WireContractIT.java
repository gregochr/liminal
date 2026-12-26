package org.gregochr.liminal;

import org.gregochr.liminal.homecontrol.HomeControlHue;
import org.gregochr.liminal.homecontrol.HomeControlSonos;
import org.gregochr.liminal.service.engine.EngineNews;
import org.gregochr.liminal.service.engine.EngineSession;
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
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

/**
 * The bytes the API answers and what it takes, as text: what the screens and a signed-in phone rely on, whatever
 * library writes it. No JSON library is used here, so that none can hide a difference.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "spring.datasource.url=jdbc:h2:mem:liminal-wire;DB_CLOSE_DELAY=-1",
    "home-control.sonos-url=http://127.0.0.1:1", "home-control.hue-url=http://127.0.0.1:1",
    "liminal.push.allowed-hosts=push.example.test"})
@ActiveProfiles("test")
@Import(FakeEngineConfig.class)
class WireContractIT {

    private static final String VOLUMES = "\"startVolume\":5,\"targetVolume\":30,\"rampDurationMinutes\":10";
    private static final String ONE_OFF = "{\"alarmType\":\"ONE_OFF\",\"date\":\"2099-03-01\",";
    private static final String TIMED = ONE_OFF + "\"wakeTime\":\"07:00\",";
    private static final String UNREADABLE = "{\"error\":\"That request could not be read.\"}";

    private final HttpClient http = HttpClient.newHttpClient();

    @LocalServerPort private int port;
    @Autowired private FakeEngine engine;
    @Autowired private EngineNews news;
    @MockitoBean private HomeControlSonos sonos;
    @MockitoBean private HomeControlHue hue;

    private String username;
    private String token;
    private long userId;

    @BeforeEach
    void signUp() throws Exception {
        engine.sessions.clear();
        when(sonos.catalogue()).thenReturn(Optional.of(Catalogues.sonos()));
        when(hue.catalogue()).thenReturn(Optional.of(Catalogues.hue()));
        token = null;
        username = "w" + UUID.randomUUID().toString().substring(0, 8);
        HttpResponse<String> registered = call("POST", "/api/auth/register",
            "{\"username\":\"" + username + "\",\"displayName\":\"Wire\",\"password\":\"a-long-password\"}");
        assertThat(registered.statusCode()).isEqualTo(201);
        token = match(registered.body(), "^\\{\"token\":\"([\\w.-]+)\"\\}$");
        userId = Long.parseLong(match(call("GET", "/api/users/me", null).body(), "\"id\":(\\d+)"));
    }

    private static String match(String text, String pattern) {
        Matcher matcher = Pattern.compile(pattern).matcher(text);
        assertThat(matcher.find()).as(text).isTrue();
        return matcher.group(1);
    }

    private HttpResponse<String> call(String method, String path, String body, String... headers) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
            .header("Content-Type", "application/json");
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        for (int i = 0; i < headers.length; i += 2) {
            request.setHeader(headers[i], headers[i + 1]);
        }
        return http.send(request.method(method, body == null
            ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body)).build(),
            HttpResponse.BodyHandlers.ofString());
    }

    /** The answer with what differs from run to run blanked. */
    private static String blanked(HttpResponse<String> response) {
        return response.body().replaceAll("\"id\":\\d+", "\"id\":#")
            .replaceAll("\"timestamp\":\"\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\d\\.\\d{3}\\+00:00\"",
                "\"timestamp\":#");
    }

    private void answers(HttpResponse<String> response, int status, String body) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        assertThat(blanked(response)).isEqualTo(body);
    }

    /** An object written from an unordered map: exactly these members, in whatever order. */
    private static void hasMembers(String json, String... members) {
        int length = 1 + members.length;
        for (String member : members) {
            assertThat(json).contains(member);
            length += member.length();
        }
        assertThat(json).startsWith("{").endsWith("}").hasSize(length);
    }

    private static String alarm(String type, String days, String date, String time, boolean enabled) {
        return "{\"id\":#,\"alarmType\":\"" + type + "\",\"days\":" + days + ",\"date\":" + date
            + ",\"wakeTime\":\"" + time + "\"," + VOLUMES + ",\"enabled\":" + enabled + "}";
    }

    @Test
    void alarmsAreWrittenWithTheirMembersInOrderNullsKeptAndDatesAsText() throws Exception {
        String weekly = alarm("RECURRING", "[\"MONDAY\",\"SUNDAY\"]", "null", "07:00:00", true);
        String once = alarm("ONE_OFF", "[]", "\"2099-03-01\"", "07:00:00", true);

        answers(call("POST", "/api/alarms", "{\"alarmType\":\"RECURRING\",\"days\":[\"SUNDAY\",\"MONDAY\"],"
            + "\"wakeTime\":\"07:00\"," + VOLUMES + "}"), 201, weekly);
        answers(call("POST", "/api/alarms", TIMED + VOLUMES + "}"), 201, once);

        answers(call("GET", "/api/alarms", null), 200, "[" + weekly + "," + once + "]");
    }

    @Test
    void anAlarmBodyIsReadAsLenientlyAsBefore() throws Exception {
        String once = alarm("ONE_OFF", "[]", "\"2099-03-01\"", "07:00:00", true);
        String off = once.replace("\"enabled\":true", "\"enabled\":false");
        for (String body : List.of(
                TIMED + VOLUMES + ",\"unknown\":{\"a\":[1]}}",
                TIMED + VOLUMES + "} trailing",
                TIMED + "\"startVolume\":1," + VOLUMES + "}",
                TIMED + "\"startVolume\":\"5\",\"targetVolume\":30.9,\"rampDurationMinutes\":\"10\"}",
                "{\"alarmType\":1,\"date\":\"2099-03-01\",\"wakeTime\":\"07:00\"," + VOLUMES + "}",
                "{\"alarmType\":\"ONE_OFF\",\"date\":[2099,3,1],\"wakeTime\":[7,0]," + VOLUMES + "}",
                "{\"alarmType\":\"ONE_OFF\",\"date\":\"2099-03-01T00:00:00Z\",\"wakeTime\":\"07:00:00\","
                    + VOLUMES + "}")) {
            answers(call("POST", "/api/alarms", body), 201, once);
        }
        answers(call("POST", "/api/alarms", TIMED + VOLUMES + ",\"enabled\":\"false\"}"), 201, off);
        answers(call("POST", "/api/alarms", TIMED + VOLUMES + ",\"enabled\":0}"), 201, off);
        answers(call("POST", "/api/alarms", "{\"alarmType\":\"RECURRING\",\"days\":[0,\"1\"],\"wakeTime\":\"07:00\","
            + VOLUMES + "}"), 201, alarm("RECURRING", "[\"MONDAY\",\"TUESDAY\"]", "null", "07:00:00", true));
    }

    private void refusedForFields(HttpResponse<String> response, String error, String fields) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(400);
        hasMembers(response.body(), "\"error\":\"" + error + "\"", "\"fields\":" + fields);
    }

    @Test
    void anAlarmBodyIsRefusedWhereItWasBefore() throws Exception {
        for (String body : List.of(
                "{\"alarmType\":\"one_off\",\"date\":\"2099-03-01\",\"wakeTime\":\"07:00\"," + VOLUMES + "}",
                "{\"alarmType\":\"\",\"date\":\"2099-03-01\",\"wakeTime\":\"07:00\"," + VOLUMES + "}",
                TIMED + "\"days\":\"\"," + VOLUMES + "}",
                "{\"alarmType\":\"RECURRING\",\"days\":\"MONDAY\",\"wakeTime\":\"07:00\"," + VOLUMES + "}",
                TIMED + "\"startVolume\":true,\"targetVolume\":30,\"rampDurationMinutes\":10}",
                TIMED + "\"startVolume\":99999999999,\"targetVolume\":30,\"rampDurationMinutes\":10}",
                "", "null", "[]", "nonsense")) {
            answers(call("POST", "/api/alarms", body), 400, UNREADABLE);
        }
        refusedForFields(call("POST", "/api/alarms",
            "{\"alarmType\":\"ONE_OFF\",\"date\":\"2099-03-01\",\"wakeTime\":\"07:00:00.5\"," + VOLUMES + "}"),
            "Please check what you entered.", "{\"wakeTime\":\"Choose a time to the minute, without seconds.\"}");
        refusedForFields(call("POST", "/api/alarms",
            "{\"alarmType\":\"ONE_OFF\",\"date\":\"\",\"wakeTime\":\"07:00\"," + VOLUMES + "}"),
            "Please check what you entered.", "{\"date\":\"Choose a date.\"}");
        refusedForFields(call("POST", "/api/alarms",
            "{\"alarmType\":\"ONE_OFF\",\"date\":\"2099-03-01\",\"wakeTime\":\"\"," + VOLUMES + "}"),
            "Validation failed", "{\"wakeTime\":\"Choose a time.\"}");
        refusedForFields(call("POST", "/api/alarms",
            TIMED + "\"startVolume\":\"\",\"targetVolume\":30,\"rampDurationMinutes\":10}"),
            "Validation failed", "{\"startVolume\":\"Choose a starting volume.\"}");
    }

    @Test
    void switchingAnAlarmTakesTheSameValuesForTrueAndFalse() throws Exception {
        String id = match(call("POST", "/api/alarms", TIMED + VOLUMES + "}").body(), "\"id\":(\\d+)");
        String path = "/api/alarms/" + id + "/enabled";
        String on = alarm("ONE_OFF", "[]", "\"2099-03-01\"", "07:00:00", true);

        answers(call("PATCH", path, "{\"enabled\":\"false\"}"), 200,
            on.replace("\"enabled\":true", "\"enabled\":false"));
        answers(call("PATCH", path, "{\"enabled\":1}"), 200, on);
        answers(call("PATCH", path, "{\"enabled\":true,\"x\":true}"), 200, on);
        answers(call("PATCH", path, "{\"enabled\":\"yes\"}"), 400, UNREADABLE);
        answers(call("PATCH", path, "{\"enabled\":true,\"x\":\"y\"}"), 400, UNREADABLE);
    }

    @Test
    void registeringTurnsNumbersIntoTextAndRefusesAList() throws Exception {
        token = null;
        String name = "n" + System.nanoTime();

        HttpResponse<String> numbers = call("POST", "/api/auth/register",
            "{\"username\":\"" + name + "\",\"displayName\":true,\"password\":1.5,\"x\":null}");

        assertThat(numbers.statusCode()).isEqualTo(201);
        for (String password : List.of("\"1.5\"", "1.5")) {
            assertThat(call("POST", "/api/auth/login",
                "{\"username\":\"" + name + "\",\"password\":" + password + "}").statusCode()).isEqualTo(200);
        }
        answers(call("POST", "/api/auth/register", "{\"username\":[\"a\"]}"), 400, UNREADABLE);
        answers(call("POST", "/api/auth/register",
            "{\"username\":\"" + name + "\",\"displayName\":\"a\",\"password\":\"a\"}"), 409,
            "{\"error\":\"Username already taken: " + name + "\"}");
        answers(call("POST", "/api/auth/login",
            "{\"username\":\"" + name + "\",\"password\":\"" + "x".repeat(100) + "\"}"), 401,
            "{\"error\":\"Invalid username or password\"}");
    }

    @Test
    void theSignedInUserAndTheOtherSmallAnswers() throws Exception {
        hasMembers(call("GET", "/api/users/me", null).body(), "\"id\":" + userId,
            "\"username\":\"" + username + "\"", "\"displayName\":\"Wire\"", "\"role\":\"USER\"");
        hasMembers(call("POST", "/api/events/ticket", null).body().replaceAll("[\\w-]{43}", "#"),
            "\"ticket\":\"#\"", "\"expiresInSeconds\":60");
        answers(call("GET", "/api/notifications/key", null), 200, "{\"key\":null}");
        answers(call("POST", "/api/notifications/subscribe", "{\"endpoint\":\"https://push.example.test/w\","
            + "\"expirationTime\":null,\"keys\":{\"p256dh\":1,\"auth\":\"b\",\"q\":1},\"z\":1}"), 201, "");
        answers(call("POST", "/api/notifications/test", null), 200, "{\"devices\":0}");
        answers(call("POST", "/api/sleep/stop", null), 200, "{\"outcome\":\"QUIET\"}");
    }

    @Test
    void aSnoozeSaysWhenItRingsAsTextInUtc() throws Exception {
        String id = match(call("POST", "/api/alarms", TIMED + VOLUMES + "}").body(), "\"id\":(\\d+)");
        engine.sessions.put(userId, List.of(FakeEngine.wake(Long.parseLong(id), SessionPhase.RUNNING)));

        HttpResponse<String> snoozed = call("POST", "/api/alarms/" + id + "/snooze", null);

        assertThat(snoozed.body()).matches("\\{\"alarmId\":" + id
            + ",\"restartAt\":\"\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\d(\\.\\d+)?Z\"}");
    }

    @Test
    void settingsAreTakenLenientlyAndWrittenInOrder() throws Exception {
        answers(call("GET", "/api/config", null), 200, "{\"sonosEnabled\":true,\"sonosRooms\":[],"
            + "\"wakeFavourite\":null,\"sleepFavourite\":null,\"sleepMinutes\":35,\"sleepCurve\":\"logarithmic\","
            + "\"hueEnabled\":false,\"hueGroups\":[]}");
        String saved = "{\"sonosEnabled\":true,\"sonosRooms\":[{\"key\":\"atrium\",\"name\":\"Atrium\"}],"
            + "\"wakeFavourite\":{\"key\":\"birdsong\",\"name\":\"Birdsong FM\"},\"sleepFavourite\":null,"
            + "\"sleepMinutes\":20,\"sleepCurve\":\"linear\",\"hueEnabled\":true,"
            + "\"hueGroups\":[{\"resource\":\"rooms/atrium\",\"name\":\"Atrium\"}]}";

        answers(call("PUT", "/api/config", "{\"sonosEnabled\":\"true\","
            + "\"sonosRooms\":[{\"key\":\"atrium\",\"name\":\"ignored\"}],\"wakeFavourite\":{\"key\":\"birdsong\"},"
            + "\"sleepFavourite\":null,\"sleepMinutes\":\"20\",\"sleepCurve\":\"linear\",\"hueEnabled\":1,"
            + "\"hueGroups\":[{\"resource\":\"rooms/atrium\"}],\"zz\":1}"), 200, saved);
        answers(call("GET", "/api/config", null), 200, saved);
        refusedForFields(call("PUT", "/api/config", "{}"), "Please check what you entered.",
            "{\"sonosEnabled\":\"This is missing.\",\"hueEnabled\":\"This is missing.\","
            + "\"sleepMinutes\":\"Choose between 5 and 90 minutes.\","
            + "\"sleepCurve\":\"Choose linear or logarithmic.\",\"sonosRooms\":\"This is missing.\","
            + "\"hueGroups\":\"This is missing.\"}");
    }

    @Test
    void theCatalogueKeepsItsOrderAndItsNulls() throws Exception {
        answers(call("GET", "/api/catalogue", null), 200, "{\"sonos\":{\"available\":true,\"rooms\":["
            + "{\"key\":\"atrium\",\"name\":\"Atrium\",\"volumeCap\":60,\"pinned\":true},"
            + "{\"key\":\"gallery\",\"name\":\"Gallery\",\"volumeCap\":null,\"pinned\":false}],\"favourites\":["
            + "{\"key\":\"birdsong\",\"name\":\"Birdsong FM\",\"pinned\":false},"
            + "{\"key\":\"rainfall\",\"name\":\"Rainfall FM\",\"pinned\":false}]},"
            + "\"hue\":{\"available\":true,\"rooms\":["
            + "{\"resource\":\"rooms/atrium\",\"name\":\"Atrium\",\"pinned\":true},"
            + "{\"resource\":\"rooms/gallery\",\"name\":\"Gallery\",\"pinned\":true}],\"zones\":["
            + "{\"resource\":\"zones/downstairs\",\"name\":\"Downstairs\",\"pinned\":true,"
            + "\"rooms\":[\"rooms/atrium\"]}]}}");
    }

    private static String errorBody(int status, String reason, String path) {
        return "{\"timestamp\":#,\"status\":" + status + ",\"error\":\"" + reason + "\",\"path\":\"" + path
            + "\"}";
    }

    @Test
    void whatTheControllersDoNotAnswerIsAnsweredAsBefore() throws Exception {
        answers(call("GET", "/nothing-here", null), 404, errorBody(404, "Not Found", "/nothing-here"));
        answers(call("GET", "/api/nothing-here", null), 404, errorBody(404, "Not Found", "/api/nothing-here"));
        answers(call("POST", "/api/catalogue", "{}"), 405,
            errorBody(405, "Method Not Allowed", "/api/catalogue"));
        answers(call("POST", "/api/alarms", "<a/>", "Content-Type", "application/xml"), 415,
            errorBody(415, "Unsupported Media Type", "/api/alarms"));
        answers(call("GET", "/api/alarms", null, "Accept", "application/xml"), 406, "");
        answers(call("DELETE", "/api/alarms/abc", null), 400, errorBody(400, "Bad Request", "/api/alarms/abc"));
        answers(call("DELETE", "/api/alarms/999999", null), 404, "{\"error\":\"There is no such alarm.\"}");
        answers(call("GET", "/api/events", null, "Accept", "application/json"), 406,
            errorBody(406, "Not Acceptable", "/api/events"));
    }

    private static void hasSecurityHeaders(HttpResponse<?> response) {
        assertThat(response.headers().allValues("Cache-Control"))
            .containsExactly("no-cache, no-store, max-age=0, must-revalidate");
        assertThat(response.headers().allValues("Pragma")).containsExactly("no-cache");
        assertThat(response.headers().allValues("Expires")).containsExactly("0");
        assertThat(response.headers().allValues("X-Content-Type-Options")).containsExactly("nosniff");
        assertThat(response.headers().allValues("X-Frame-Options")).containsExactly("DENY");
        assertThat(response.headers().allValues("X-XSS-Protection")).containsExactly("0");
        assertThat(response.headers().allValues("Set-Cookie")).isEmpty();
        assertThat(response.headers().allValues("Strict-Transport-Security")).isEmpty();
        assertThat(response.headers().allValues("Content-Security-Policy")).isEmpty();
        assertThat(response.headers().allValues("Access-Control-Allow-Origin")).isEmpty();
    }

    @Test
    void refusalsHaveNoBodyAndEveryAnswerTheSameHeaders() throws Exception {
        HttpResponse<String> mine = call("GET", "/api/users/me", null);
        assertThat(mine.headers().allValues("Content-Type")).containsExactly("application/json");
        hasSecurityHeaders(mine);
        String ticket = match(call("POST", "/api/events/ticket", null).body(), "\"ticket\":\"([\\w-]+)\"");
        token = null;

        HttpResponse<String> nobody = call("GET", "/api/alarms", null);
        answers(nobody, 401, "");
        assertThat(nobody.headers().allValues("WWW-Authenticate")).isEmpty();
        hasSecurityHeaders(nobody);
        // A ticket opens the stream and nothing else.
        answers(call("GET", "/api/alarms?ticket=" + ticket, null), 403,
            errorBody(403, "Forbidden", "/api/alarms"));
        // No CORS is set up: a preflight from elsewhere is allowed nothing, signed in or not.
        preflightIsAllowedNothing(401, "");
        token = mine.request().headers().firstValue("Authorization").orElseThrow().substring("Bearer ".length());
        // Signed in, it is answered as any OPTIONS is, and still with no header that would let a browser go on. Before
        // Spring Framework 7 this was 403.
        preflightIsAllowedNothing(200, "");
    }

    private void preflightIsAllowedNothing(int status, String body) throws Exception {
        HttpResponse<String> preflight = call("OPTIONS", "/api/alarms", null, "Origin",
            "https://elsewhere.example.test", "Access-Control-Request-Method", "GET");
        answers(preflight, status, body);
        assertThat(preflight.headers().allValues("Access-Control-Allow-Origin")).isEmpty();
    }

    @Test
    void healthAndTheOtherActuatorPathsAreAsTheyWere() throws Exception {
        token = null;
        HttpResponse<String> health = call("GET", "/actuator/health", null);

        answers(health, 200, "{\"status\":\"UP\"}");
        assertThat(health.headers().allValues("Content-Type"))
            .containsExactly("application/vnd.spring-boot.actuator.v3+json");
        answers(call("GET", "/actuator/health/liveness", null), 404, "");
        answers(call("GET", "/actuator/health/readiness", null), 404, "");
    }

    @Test
    void theFormerDatabaseConsoleAnswersAsAnyUnknownPathDoes() throws Exception {
        token = null;

        HttpResponse<String> console = call("GET", "/h2-console/", null);
        HttpResponse<String> unknown = call("GET", "/nothing-here/", null);

        assertThat(console.statusCode()).isEqualTo(unknown.statusCode()).isEqualTo(404);
        assertThat(console.body().replaceAll("\"timestamp\":\"[^\"]+\"", "").replace("/h2-console/", "/nothing-here/"))
            .isEqualTo(unknown.body().replaceAll("\"timestamp\":\"[^\"]+\"", ""));
    }

    private static String line(BufferedReader reader) throws Exception {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return reader.readLine();
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        }).get(10, TimeUnit.SECONDS);
    }

    /** The lines of the next event, up to the blank line that ends it; heartbeats are passed over. */
    private static List<String> event(BufferedReader reader) throws Exception {
        List<String> lines = new ArrayList<>();
        String next = line(reader);
        while (!next.isEmpty() || lines.isEmpty()) {
            if (!next.isEmpty() && !next.startsWith(":")) {
                lines.add(next);
            }
            next = line(reader);
        }
        return lines;
    }

    /** A browser drops one space after the colon: Spring Framework 7 writes it, its predecessor did not. */
    private static String asAnEventSourceReadsIt(String line) {
        assertThat(line).startsWith("data: ");
        return "data:" + line.substring("data: ".length());
    }

    @Test
    void theEventStreamWritesTheSameBytes() throws Exception {
        // An alarm that is on, so that there are banners, which have a member that is null.
        assertThat(call("POST", "/api/alarms", TIMED + VOLUMES + "}").statusCode()).isEqualTo(201);
        engine.sessions.put(userId, List.of(
            new EngineSession(null, Instant.parse("2026-03-02T22:00:00Z"), SessionPhase.RUNNING, 20, null,
                Instant.parse("2026-03-02T22:00:00.123456789Z"), Instant.parse("2026-03-02T23:00:00Z")),
            new EngineSession(1L, Instant.parse("2026-03-02T07:00:00Z"), SessionPhase.STARTING, null, 40,
                Instant.parse("2026-03-02T07:00:00.100Z"), null)));
        String ticket = match(call("POST", "/api/events/ticket", null).body(), "\"ticket\":\"([\\w-]+)\"");
        token = null;
        HttpResponse<InputStream> stream = http.send(HttpRequest.newBuilder(
            URI.create("http://127.0.0.1:" + port + "/api/events?ticket=" + ticket)).build(),
            HttpResponse.BodyHandlers.ofInputStream());
        assertThat(stream.statusCode()).isEqualTo(200);
        assertThat(stream.headers().allValues("Content-Type")).containsExactly("text/event-stream");
        assertThat(stream.headers().allValues("Cache-Control")).containsExactly("no-cache");

        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(stream.body(), StandardCharsets.UTF_8))) {
            List<String> state = event(reader);
            assertThat(state).hasSize(2).startsWith("event:state");
            String picture = asAnEventSourceReadsIt(state.get(1));
            assertThat(picture.replaceAll("\"alarms\":\"[0-9a-f-]{36}\"", "\"alarms\":#")).isEqualTo(
                "data:{\"sleep\":{\"phase\":\"RUNNING\",\"volume\":20,\"targetVolume\":null,"
                + "\"startAt\":\"2026-03-02T22:00:00.123456789Z\",\"endAt\":\"2026-03-02T23:00:00Z\"},"
                + "\"wakes\":[{\"alarmId\":1,\"phase\":\"STARTING\",\"volume\":null,\"targetVolume\":40,"
                + "\"startAt\":\"2026-03-02T07:00:00.100Z\",\"endAt\":null}],\"snoozes\":[],"
                + "\"banners\":[{\"kind\":\"NOT_SET_UP\",\"name\":null},{\"kind\":\"NO_ALERTS\",\"name\":null}],"
                + "\"alarms\":#}");

            news.sleepFailed(userId, "No \"music\" é");

            List<String> failed = event(reader);
            assertThat(failed).containsExactly("event:sleep:failed", "data: {\"reason\":\"No \\\"music\\\" é\"}");
            news.wakeFailed(userId, 3, "No music");
            List<String> wake = event(reader);
            assertThat(wake).hasSize(2).startsWith("event:wake:failed");
            hasMembers(asAnEventSourceReadsIt(wake.get(1)).substring("data:".length()), "\"alarmId\":3",
                "\"reason\":\"No music\"");
        }
    }
}
