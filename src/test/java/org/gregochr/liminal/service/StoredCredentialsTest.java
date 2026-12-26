package org.gregochr.liminal.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

/**
 * A sign-in made and a password stored before an upgrade are still good after it. Both were made by the libraries of
 * Spring Boot 3.5; neither may be made afresh here.
 */
class StoredCredentialsTest {

    private static final String TOKEN = "eyJhbGciOiJIUzM4NCJ9."
        + "eyJzdWIiOiI3IiwidXNlcm5hbWUiOiJhbGljZSIsImlhdCI6MTc5ODI4MTMzMCwiZXhwIjo0MTAyNDQ0ODAwfQ."
        + "CTkeX-4iB20QIIHPtd1cd7mGLkW9zqjxHCOH0EqSsR_sWfIdB1Aq6vhEs84vfOn_";

    @Test
    void aTokenSignedBeforeIsStillTaken() {
        JwtService jwt = new JwtService("integration-test-secret-that-is-at-least-32-bytes-long", null);

        assertThat(jwt.isValid(TOKEN)).isTrue();
        assertThat(jwt.extractUserId(TOKEN)).isEqualTo(7L);
        assertThat(jwt.extractUsername(TOKEN)).isEqualTo("alice");
    }

    @Test
    void aPasswordHashedBeforeStillMatches() {
        String hash = "$2a$10$6BAeeYn7XU0ogADd0YJbXuPAM3Btzmh9uijnsDVEc0wM3Y.aXVYOG";

        assertThat(new BCryptPasswordEncoder().matches("correct-horse-battery", hash)).isTrue();
        assertThat(new BCryptPasswordEncoder().matches("correct-horse-batterz", hash)).isFalse();
    }
}
