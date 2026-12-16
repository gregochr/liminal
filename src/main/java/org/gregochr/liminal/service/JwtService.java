package org.gregochr.liminal.service;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.core.env.Environment;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;

/** Issues and validates the bearer tokens that authenticate API calls. */
@Service
public class JwtService {

    private static final long EXPIRATION_MS = 7 * 24 * 60 * 60 * 1000; // 7 days

    /**
     * The value {@code application.yml} falls back to, which is committed to git.
     *
     * <p>Named here so production can refuse to start on it. Anyone reading the repository
     * knows this string, and the token principal is just the user id — so with this key an
     * attacker can mint a valid token for any account, and (before the ownership fix) reach
     * every alarm in the system. It is fine for local development and catastrophic anywhere
     * else, which is exactly the kind of default that needs a guard rather than a comment.
     */
    static final String DEV_DEFAULT_SECRET = "default-dev-secret-that-is-at-least-32-bytes-long";

    /** HMAC-SHA256 needs 256 bits; a shorter key is rejected by the library anyway. */
    static final int MIN_SECRET_BYTES = 32;

    private final SecretKey key;

    /** Creates the service with the signing secret, refusing the development default outside development. */
    public JwtService(@Value("${jwt.secret:" + DEV_DEFAULT_SECRET + "}") String secret,
                      Environment environment) {
        requireUsableSecret(secret, environment);
        this.key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Refuses to start production with a secret that cannot protect anything.
     *
     * <p>Fail closed, deliberately. A health-critical app that will not boot is far better
     * than one that boots happily and signs tokens anyone can forge — the first is noticed
     * within seconds, the second is noticed when someone else stops your alarms.
     *
     * <p>Only enforced under the prod profile so local development and tests need no setup.
     * The empty case matters as much as the default: docker-compose passes
     * {@code JWT_SECRET: ${JWT_SECRET}} with no compose-level fallback, so a missing .env
     * entry yields an empty string rather than the default — which would otherwise sail past
     * a check that only looked for the known value.
     */
    private static void requireUsableSecret(String secret, Environment environment) {
        if (environment == null || !List.of(environment.getActiveProfiles()).contains("prod")) {
            return;
        }
        if (secret == null || secret.isBlank()) {
            throw new IllegalStateException(
                    "JWT_SECRET is not set. Refusing to start: tokens would be unsignable or "
                            + "forgeable. Set JWT_SECRET to a random value of at least "
                            + MIN_SECRET_BYTES + " bytes.");
        }
        if (DEV_DEFAULT_SECRET.equals(secret)) {
            throw new IllegalStateException(
                    "JWT_SECRET is still the development default, which is committed to this "
                            + "repository. Refusing to start: anyone could mint a token for any "
                            + "account. Set JWT_SECRET to a random value of at least "
                            + MIN_SECRET_BYTES + " bytes.");
        }
        if (secret.getBytes(StandardCharsets.UTF_8).length < MIN_SECRET_BYTES) {
            throw new IllegalStateException(
                    "JWT_SECRET is shorter than " + MIN_SECRET_BYTES + " bytes. Refusing to "
                            + "start: HMAC-SHA256 requires at least that much key material.");
        }
    }

    /** Issues a signed token for the user. */
    public String generateToken(Long userId, String username) {
        return Jwts.builder()
                .subject(userId.toString())
                .claim("username", username)
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + EXPIRATION_MS))
                .signWith(key)
                .compact();
    }

    /** Reads the user id from a token. */
    public Long extractUserId(String token) {
        Claims claims = parseClaims(token);
        return Long.parseLong(claims.getSubject());
    }

    /** Reads the username from a token. */
    public String extractUsername(String token) {
        Claims claims = parseClaims(token);
        return claims.get("username", String.class);
    }

    /** Tells whether a token's signature and expiry are valid. */
    public boolean isValid(String token) {
        try {
            Claims claims = parseClaims(token);
            return claims.getExpiration().after(new Date());
        } catch (Exception e) {
            return false;
        }
    }

    private Claims parseClaims(String token) {
        return Jwts.parser()
                .verifyWith(key)
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }
}
