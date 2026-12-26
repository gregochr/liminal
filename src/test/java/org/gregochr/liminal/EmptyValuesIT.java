package org.gregochr.liminal;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/** A null where a list, an entry or an object is wanted is the caller's mistake, and is answered as one. */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:liminal-empty;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class EmptyValuesIT {

    private static final String ALARM = "{\"alarmType\":\"RECURRING\",\"days\":%s,\"wakeTime\":\"%s\","
        + "\"startVolume\":1,\"targetVolume\":2,\"rampDurationMinutes\":3}";
    private static final String SETTINGS = "{\"sonosEnabled\":false,\"hueEnabled\":false,\"sleepMinutes\":30,"
        + "\"sleepCurve\":\"linear\",\"sonosRooms\":%s,\"hueGroups\":%s,\"wakeFavourite\":%s}";

    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired private MockMvc mockMvc;

    private String token;
    private long alarm;

    @BeforeAll
    void signUp() throws Exception {
        String person = "{\"username\":\"empty\",\"displayName\":\"E\",\"password\":\"correct-horse-battery\"}";
        String answer = send(HttpMethod.POST, "/api/auth/register", person).getContentAsString();
        token = JSON.readTree(answer).path("token").asString();
        String monday = ALARM.formatted("[\"MONDAY\"]", "07:00");
        String made = send(HttpMethod.POST, "/api/alarms", monday).getContentAsString();
        alarm = JSON.readTree(made).path("id").asLong();
    }

    private MockHttpServletResponse send(HttpMethod method, String path, String body) throws Exception {
        var call = request(method, URI.create(path)).contentType(MediaType.APPLICATION_JSON).content(body);
        if (token != null) {
            call.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        }
        return mockMvc.perform(call).andReturn().getResponse();
    }

    private String path(String template) {
        return template.replace("{id}", String.valueOf(alarm));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "POST|/api/alarms|[null]",
        "POST|/api/alarms|[\"MONDAY\",null]",
        "PUT|/api/alarms/{id}|[null]",
        "PUT|/api/alarms/{id}|[\"MONDAY\",null,\"FRIDAY\"]"})
    void anEmptyDayIsRefusedWithASentence(String method, String path, String days) throws Exception {
        MockHttpServletResponse answer = send(HttpMethod.valueOf(method), path(path), ALARM.formatted(days, "07:00"));

        assertThat(answer.getStatus()).isEqualTo(400);
        assertThat(answer.getContentAsString())
            .contains("\"days\":\"One of the days is empty. Choose the days again.\"");
    }

    @ParameterizedTest
    @CsvSource({"POST, /api/alarms, 06:59:59.999999", "PUT, /api/alarms/{id}, 07:00:30"})
    void aTimeFinerThanAMinuteIsRefusedWithASentence(String method, String path, String time) throws Exception {
        MockHttpServletResponse answer =
            send(HttpMethod.valueOf(method), path(path), ALARM.formatted("[\"MONDAY\"]", time));

        assertThat(answer.getStatus()).isEqualTo(400);
        assertThat(answer.getContentAsString())
            .contains("\"wakeTime\":\"Choose a time to the minute, without seconds.\"");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "[null]|[]|null", "null|[]|null", "[{\"key\":null}]|[]|null", "[]|[null]|null", "[]|null|null",
        "[]|[{\"resource\":null}]|null", "[]|[]|{\"key\":null}"})
    void anEmptySettingIsRefused(String rooms, String groups, String favourite) throws Exception {
        assertThat(send(HttpMethod.PUT, "/api/config", SETTINGS.formatted(rooms, groups, favourite)).getStatus())
            .isEqualTo(400);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "POST|/api/alarms|null|400",
        "PUT|/api/alarms/{id}|null|400",
        "PATCH|/api/alarms/{id}/enabled|null|400",
        "PATCH|/api/alarms/{id}/enabled|{\"enabled\":null}|400",
        "PUT|/api/config|null|400",
        "POST|/api/notifications/subscribe|null|400",
        "POST|/api/notifications/subscribe|{\"endpoint\":null,\"keys\":null}|400",
        "POST|/api/notifications/subscribe|{\"endpoint\":\"https://push.example.test/a\",\"keys\":null}|400",
        "DELETE|/api/notifications/subscribe|null|400",
        "DELETE|/api/notifications/subscribe|{\"endpoint\":null}|400",
        "POST|/api/auth/register|null|400",
        "POST|/api/auth/register|{\"username\":null,\"displayName\":null,\"password\":null}|400",
        "POST|/api/auth/login|null|400",
        "POST|/api/auth/login|{\"username\":null,\"password\":null}|401"})
    void anEmptyBodyOrMemberIsNeverAServerError(String method, String path, String body, int status) throws Exception {
        assertThat(send(HttpMethod.valueOf(method), path(path), body).getStatus()).isEqualTo(status);
    }
}
