package org.gregochr.liminal;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.io.UnsupportedEncodingException;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Registration and login against the real database and password encoder, with fields missing or unusable. */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:liminal-auth;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AuthApiIT {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String PASSWORD = "correct-horse-battery";
    private static final String BAD_CREDENTIALS = "{\"error\":\"Invalid username or password\"}";

    @Autowired private MockMvc mockMvc;

    private static Map<String, String> fields(String username, String displayName, String password) {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("username", username);
        fields.put("displayName", displayName);
        fields.put("password", password);
        return fields;
    }

    private String answer(String path, Map<String, String> body, int status)
            throws Exception {
        var response = mockMvc.perform(post(path).contentType(MediaType.APPLICATION_JSON)
                .content(write(body))).andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(status);
        return text(response);
    }

    private static String write(Map<String, String> body) throws JsonProcessingException {
        return JSON.writeValueAsString(body);
    }

    private static String text(org.springframework.mock.web.MockHttpServletResponse response)
            throws UnsupportedEncodingException {
        return response.getContentAsString();
    }

    private void refused(Map<String, String> body, String field, String sentence) throws Exception {
        assertThat(JSON.readTree(answer("/api/auth/register", body, 400))).isEqualTo(JSON.valueToTree(Map.of(
                "error", "Please check what you entered.", "fields", Map.of(field, sentence))));
    }

    @Test
    void aRegistrationWithAFieldMissingIsRefusedForThatField() throws Exception {
        refused(fields(null, "Name", PASSWORD), "username", "Choose a username.");
        refused(fields("  ", "Name", PASSWORD), "username", "Choose a username.");
        refused(fields("no-display", null, PASSWORD), "displayName", "Enter your name.");
        refused(fields("no-password", "Name", null), "password", "Choose a password.");
        refused(fields("blank-password", "Name", " "), "password", "Choose a password.");
    }

    @Test
    void aValueTooLongToKeepIsRefusedAndTheLongestIsAccepted() throws Exception {
        refused(fields("u".repeat(256), "Name", PASSWORD), "username", "Use no more than 255 characters.");
        refused(fields("long-display", "d".repeat(256), PASSWORD), "displayName",
                "Use no more than 255 characters.");
        refused(fields("long-password", "Name", "p".repeat(73)), "password", "Choose a shorter password.");
        refused(fields("wide-password", "Name", "é".repeat(37)), "password", "Choose a shorter password.");

        assertThat(answer("/api/auth/register", fields("u".repeat(255), "d".repeat(255), "é".repeat(36)), 201))
                .contains("token");
    }

    @Test
    void aLoginWithSomethingMissingIsAnsweredLikeAWrongPasswordWhetherOrNotTheAccountExists() throws Exception {
        answer("/api/auth/register", fields("exists", "Name", PASSWORD), 201);

        for (Map<String, String> body : java.util.List.of(fields("exists", null, null),
                fields("nobody", null, null), fields(null, null, PASSWORD))) {
            assertThat(answer("/api/auth/login", body, 401)).isEqualTo(BAD_CREDENTIALS);
        }
    }
}
