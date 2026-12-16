package org.gregochr.liminal.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;

class OAuthStateServiceTest {

    private static final String SECRET = "a-test-secret-that-is-at-least-32-bytes-long";

    private OAuthStateService service;

    @BeforeEach
    void setUp() {
        service = new OAuthStateService(SECRET);
    }

    @Test
    void roundTripsTheIssuingUser() {
        assertThat(service.verify(service.issue(42L))).contains(42L);
    }

    @Test
    void refusesStateNamingADifferentUser() {
        // The actual Sonos vulnerability: state was userId + ":" + UUID and the callback read
        // the id straight back out, so anyone with a valid authorization code could overwrite
        // another user's refresh token and silently break their alarms.
        String forged = enc("9999:nonce:" + Instant.now().plusSeconds(600).getEpochSecond())
                + "." + enc("not-a-real-signature");

        assertThat(service.verify(forged)).isEmpty();
    }

    @Test
    void refusesStateWhoseUserIdWasEditedAfterSigning() {
        // Tampering with a genuinely-signed state must fail, not just an invented one.
        String real = service.issue(42L);
        String payload = new String(dec(real.substring(0, real.indexOf('.'))), StandardCharsets.UTF_8);
        String tampered = enc(payload.replaceFirst("^42:", "9999:").getBytes(StandardCharsets.UTF_8))
                + real.substring(real.indexOf('.'));

        assertThat(service.verify(tampered)).isEmpty();
    }

    @Test
    void refusesStateSignedWithADifferentSecret() {
        String otherInstance = new OAuthStateService("a-different-secret-also-32-bytes-long!").issue(42L);

        assertThat(service.verify(otherInstance)).isEmpty();
    }

    @Test
    void refusesExpiredState() throws Exception {
        assertThat(service.verify(expired(42L)))
                .as("an old authorization URL must stop working")
                .isEmpty();
    }

    @Test
    void refusesMalformedNullAndEmptyState() {
        assertThat(service.verify(null)).isEmpty();
        assertThat(service.verify("")).isEmpty();
        assertThat(service.verify("no-dot-separator")).isEmpty();
        assertThat(service.verify(".")).isEmpty();
        assertThat(service.verify("only-payload.")).isEmpty();
        assertThat(service.verify(".only-signature")).isEmpty();
        assertThat(service.verify("!!!not-base64!!!.!!!also-not!!!")).isEmpty();
    }

    @Test
    void issuesADifferentStateEachTime() {
        // A deterministic state would be replayable and derivable from the user id alone.
        assertThat(service.issue(42L)).isNotEqualTo(service.issue(42L));
    }

    @Test
    void theStateKeyIsNotTheRawJwtSecret() throws Exception {
        // Derived rather than reused, so a state value can never be confused for, or
        // substituted with, a session token.
        Field f = OAuthStateService.class.getDeclaredField("signingKey");
        f.setAccessible(true);
        assertThat((byte[]) f.get(service)).isNotEqualTo(SECRET.getBytes(StandardCharsets.UTF_8));
    }

    /** Signs a payload whose expiry is already past, using the service's own key. */
    private String expired(long userId) throws Exception {
        String payload = userId + ":nonce:" + (Instant.now().getEpochSecond() - 1);
        java.lang.reflect.Method sign =
                OAuthStateService.class.getDeclaredMethod("sign", String.class);
        sign.setAccessible(true);
        return enc(payload.getBytes(StandardCharsets.UTF_8)) + "." + enc((byte[]) sign.invoke(service, payload));
    }

    private static String enc(String s) {
        return enc(s.getBytes(StandardCharsets.UTF_8));
    }

    private static String enc(byte[] b) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    private static byte[] dec(String s) {
        return Base64.getUrlDecoder().decode(s);
    }
}
