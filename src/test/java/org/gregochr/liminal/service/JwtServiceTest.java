package org.gregochr.liminal.service;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.core.env.Environment;
import org.springframework.mock.env.MockEnvironment;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtServiceTest {

    private JwtService jwtService;

    @BeforeEach
    void setUp() {
        jwtService = new JwtService("test-secret-key-that-is-at-least-32-bytes-long", null);
    }

    @Test
    void generateToken_producesValidToken() {
        String token = jwtService.generateToken(1L, "alice");

        assertThat(token).isNotBlank();
        assertThat(jwtService.isValid(token)).isTrue();
    }

    @Test
    void extractUserId_returnsCorrectId() {
        String token = jwtService.generateToken(42L, "bob");

        assertThat(jwtService.extractUserId(token)).isEqualTo(42L);
    }

    @Test
    void extractUsername_returnsCorrectUsername() {
        String token = jwtService.generateToken(1L, "alice");

        assertThat(jwtService.extractUsername(token)).isEqualTo("alice");
    }

    @Test
    void isValid_returnsFalseForTamperedToken() {
        String token = jwtService.generateToken(1L, "alice");
        String tampered = token + "x";

        assertThat(jwtService.isValid(tampered)).isFalse();
    }

    @Test
    void isValid_returnsFalseForGarbage() {
        assertThat(jwtService.isValid("not.a.jwt")).isFalse();
    }

    @Test
    void isValid_returnsFalseForDifferentSecret() {
        JwtService other = new JwtService("different-secret-key-that-is-also-32-bytes!", null);
        String token = other.generateToken(1L, "alice");

        assertThat(jwtService.isValid(token)).isFalse();
    }

    // -- Production refuses to start with a secret that cannot protect anything --
    //
    // null Environment above means "not production", which is how every other test in this
    // class stays setup-free. These pass a real prod environment to exercise the guard.

    private static Environment prodEnvironment() {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("prod");
        return env;
    }

    @Test
    void refusesToStartInProductionWithTheCommittedDefaultSecret() {
        assertThatThrownBy(() -> new JwtService(JwtService.DEV_DEFAULT_SECRET, prodEnvironment()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("committed to this repository");
    }

    @Test
    void refusesToStartInProductionWithAnEmptySecret() {
        // docker-compose passes JWT_SECRET: ${JWT_SECRET} with no fallback, so a missing .env
        // entry yields "" rather than the default — a check that only looked for the known
        // value would wave this straight through.
        assertThatThrownBy(() -> new JwtService("", prodEnvironment()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not set");
    }

    @Test
    void refusesToStartInProductionWithATooShortSecret() {
        assertThatThrownBy(() -> new JwtService("too-short", prodEnvironment()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("shorter than");
    }

    @Test
    void startsInProductionWithAProperSecret() {
        assertThatCode(() -> new JwtService("a-genuinely-random-production-secret-value", prodEnvironment()))
                .doesNotThrowAnyException();
    }

    @Test
    void allowsTheDevelopmentDefaultOutsideProduction() {
        // Local development and tests must need no setup — the guard is about production.
        assertThatCode(() -> new JwtService(JwtService.DEV_DEFAULT_SECRET, new MockEnvironment()))
                .doesNotThrowAnyException();
    }

    @Test
    void aProductionSecretOfExactlyTheLeastLengthIsAccepted() {
        assertThatCode(() -> new JwtService("a".repeat(32), prodEnvironment())).doesNotThrowAnyException();
    }

    @Test
    void aTokenThatSaysNothingAboutWhenItEndsIsNotValid() {
        String secret = "test-secret-key-that-is-at-least-32-bytes-long";
        String endless = io.jsonwebtoken.Jwts.builder().subject("1")
            .signWith(io.jsonwebtoken.security.Keys.hmacShaKeyFor(secret.getBytes(
                java.nio.charset.StandardCharsets.UTF_8)))
            .compact();

        assertThat(jwtService.isValid(endless)).isFalse();
    }

    @Test
    void refusesToStartInProductionWithNoSecretAtAll() {
        Environment production = prodEnvironment();

        assertThatThrownBy(() -> new JwtService(null, production))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not set");
    }
}
