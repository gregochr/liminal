package org.gregochr.liminal.config;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * Guards the premise that lets {@code SecurityConfig} disable CSRF protection.
 *
 * <p>CSRF disabling is only safe because this API is stateless and bearer-token authenticated: the token lives in
 * the browser's localStorage and travels in the {@code Authorization} header, never in a cookie, so a cross-site
 * request has no ambient credential to ride. The SpotBugs exclusion for {@code SPRING_CSRF_PROTECTION_DISABLED} and
 * the accepted CodeQL entry for {@code java/spring-disabled-csrf-protection} both rest on that premise.
 *
 * <p><strong>If this test fails, do not change the test.</strong> It means the API has started to set a cookie,
 * create an HTTP session or accept credentials some other ambient way (for example a cookie-based login). At that
 * point CSRF protection must be switched back on in {@code SecurityConfig}, and the exclusion and the accepted
 * entry removed, in the same change.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class StatelessAuthIT {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired private MockMvc mockMvc;

    @Test
    void loginSetsNoCookieAndCreatesNoSession() throws Exception {
        register("stateless-login");

        MvcResult login = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(credentials("stateless-login")))
                .andReturn();

        assertThat(login.getResponse().getStatus()).isEqualTo(200);
        assertNoCookieAndNoSession(login);
    }

    @Test
    void anAuthenticatedApiCallSetsNoCookieAndCreatesNoSession() throws Exception {
        String token = register("stateless-authed");

        MvcResult result = mockMvc.perform(get("/api/alarms")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andReturn();

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        assertNoCookieAndNoSession(result);
    }

    @Test
    void anUnauthenticatedCallSetsNoCookieAndCreatesNoSession() throws Exception {
        MvcResult result = mockMvc.perform(get("/api/alarms")).andReturn();

        assertThat(result.getResponse().getStatus()).isEqualTo(401);
        assertNoCookieAndNoSession(result);
    }

    @Test
    void aStateChangingRequestWithoutAnAuthorizationHeaderIsRejected() throws Exception {
        String token = register("stateless-write");
        String alarm = "{\"alarmType\":\"RECURRING\",\"days\":[\"MONDAY\"],\"wakeTime\":\"07:00\","
                + "\"startVolume\":10,\"targetVolume\":50,\"rampDurationMinutes\":10,\"enabled\":true}";

        MvcResult create = mockMvc.perform(post("/api/alarms")
                        .contentType(MediaType.APPLICATION_JSON).content(alarm))
                .andReturn();
        MvcResult remove = mockMvc.perform(delete("/api/alarms/1")).andReturn();

        assertThat(create.getResponse().getStatus()).isEqualTo(401);
        assertThat(remove.getResponse().getStatus()).isEqualTo(401);
        // The same request with the header is accepted, so the rejection above is about the missing credential.
        MvcResult withToken = mockMvc.perform(post("/api/alarms")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content(alarm))
                .andReturn();
        assertThat(withToken.getResponse().getStatus()).isBetween(200, 299);
    }

    @Test
    void anExpiredOrForgedSignInIsAnsweredUnauthorisedWhichTheScreensSignOutOn() throws Exception {
        MvcResult result = mockMvc.perform(get("/api/alarms")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer not-a-token"))
                .andReturn();

        assertThat(result.getResponse().getStatus()).isEqualTo(401);
    }

    private String register(String username) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"displayName\":\"Stateless\","
                                + "\"password\":\"correct-horse-battery\"}"))
                .andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(201);
        assertNoCookieAndNoSession(result);
        JsonNode body = JSON.readTree(result.getResponse().getContentAsString());
        return body.get("token").asText();
    }

    private static String credentials(String username) {
        return "{\"username\":\"" + username + "\",\"password\":\"correct-horse-battery\"}";
    }

    private static void assertNoCookieAndNoSession(MvcResult result) {
        assertThat(result.getResponse().getHeaders(HttpHeaders.SET_COOKIE))
                .as("a stateless API must never set a cookie")
                .isEmpty();
        assertThat(result.getResponse().getCookies()).isEmpty();
        assertThat(result.getRequest().getSession(false))
                .as("a stateless API must never create an HTTP session")
                .isNull();
    }
}
