package org.gregochr.liminal.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.*;

class JwtServiceTest {

    private JwtService jwtService;

    @BeforeEach
    void setUp() {
        jwtService = new JwtService("test-secret-key-that-is-at-least-32-bytes-long");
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
        JwtService other = new JwtService("different-secret-key-that-is-also-32-bytes!");
        String token = other.generateToken(1L, "alice");

        assertThat(jwtService.isValid(token)).isFalse();
    }
}
