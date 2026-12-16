package org.gregochr.liminal.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;

/**
 * Signed, expiring OAuth {@code state} values that carry the initiating user.
 *
 * <p>Replaces two broken schemes.
 *
 * <p><strong>Sonos</strong> built state as {@code userId + ":" + UUID} and the callback read
 * the user id straight back out of it. {@code state} is a query parameter the caller
 * controls, so anyone holding a valid Sonos authorization code could point it at another
 * user's id and overwrite <em>their</em> refresh token — after which that user's alarms fail
 * to play, silently.
 *
 * <p><strong>Spotify</strong> generated a random state and discarded it, so the callback had
 * nothing to compare against. It also tried to recover the user from the security context,
 * which cannot work: the callback is a top-level browser redirect from Spotify and carries no
 * Authorization header, so it always failed. Verifying a signed state fixes the forgery and
 * supplies the user id the callback was missing.
 *
 * <h2>Design</h2>
 *
 * <p>{@code base64url(userId:nonce:expiryEpochSeconds).base64url(HMAC-SHA256)}. Stateless on
 * purpose — nothing to store, nothing to clean up, and it still works across a restart, which
 * matters because an OAuth round trip can straddle one.
 *
 * <p>The signing key is derived from {@code jwt.secret} rather than used directly, so a state
 * value can never be confused for or substituted with a session token. {@code jwt.secret} is
 * already required to be strong in production.
 */
@Service
@Slf4j
public class OAuthStateService {

    static final Duration TTL = Duration.ofMinutes(10);
    private static final String HMAC = "HmacSHA256";
    private static final String KEY_LABEL = "liminal-oauth-state-v1";

    private final SecureRandom random = new SecureRandom();
    private final byte[] signingKey;

    /** Creates the service with the secret that signs OAuth state values. */
    public OAuthStateService(@Value("${jwt.secret:" + JwtService.DEV_DEFAULT_SECRET + "}") String secret) {
        this.signingKey = derive(secret);
    }

    /** A state value binding this user to this authorization attempt. */
    public String issue(Long userId) {
        String nonce = Long.toUnsignedString(random.nextLong(), 36);
        String payload = userId + ":" + nonce + ":" + Instant.now().plus(TTL).getEpochSecond();
        return enc(payload.getBytes(StandardCharsets.UTF_8)) + "." + enc(sign(payload));
    }

    /**
     * The user this state was issued to, or empty if it is forged, tampered with or expired.
     *
     * <p>Every failure returns empty rather than throwing or distinguishing causes — a caller
     * cannot act differently on "bad signature" versus "expired", and saying which is free
     * information for whoever is probing.
     */
    public Optional<Long> verify(String state) {
        if (state == null || state.isBlank()) {
            return Optional.empty();
        }
        int dot = state.lastIndexOf('.');
        if (dot <= 0 || dot == state.length() - 1) {
            return Optional.empty();
        }
        try {
            String payload = new String(dec(state.substring(0, dot)), StandardCharsets.UTF_8);

            // Constant-time: a byte-by-byte comparison leaks the signature a byte at a time.
            if (!MessageDigest.isEqual(dec(state.substring(dot + 1)), sign(payload))) {
                log.warn("OAuth state rejected — signature mismatch");
                return Optional.empty();
            }
            String[] parts = payload.split(":");
            if (parts.length != 3) {
                return Optional.empty();
            }
            if (Instant.now().getEpochSecond() > Long.parseLong(parts[2])) {
                log.warn("OAuth state rejected — expired");
                return Optional.empty();
            }
            return Optional.of(Long.parseLong(parts[0]));
        } catch (Exception e) {
            log.warn("OAuth state rejected — malformed");
            return Optional.empty();
        }
    }

    private byte[] sign(String payload) {
        try {
            Mac mac = Mac.getInstance(HMAC);
            mac.init(new SecretKeySpec(signingKey, HMAC));
            return mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException("Could not sign OAuth state", e);
        }
    }

    /** Separates the state key from the session-token key that seeds it. */
    private static byte[] derive(String secret) {
        try {
            Mac mac = Mac.getInstance(HMAC);
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), HMAC));
            return mac.doFinal(KEY_LABEL.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException("Could not derive OAuth state key", e);
        }
    }

    private static String enc(byte[] b) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    private static byte[] dec(String s) {
        return Base64.getUrlDecoder().decode(s);
    }
}
