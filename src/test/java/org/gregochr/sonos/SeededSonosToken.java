package org.gregochr.sonos;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.time.Instant;
import java.util.Map;

/**
 * Pre-loads a {@link SonosClient}'s access-token cache so a test never reaches the library's
 * token refresh.
 *
 * <p>That refresh cannot currently run under this project's Spring Framework 7:
 * {@code SonosClient.refreshAccessToken} (sonos-java-client 0.1.1, compiled against Spring 6)
 * hands an {@code HttpHeaders} to {@code HttpEntity} as a {@code MultiValueMap}, which
 * {@code HttpHeaders} stopped being in Spring 7, and the call dies with an
 * {@code IncompatibleClassChangeError}. It is a separate defect from the one these tests
 * cover, so they route around it rather than depend on it — delete this class when the
 * library is fixed and let the tests drive a real refresh.
 *
 * <p>Reflection, because the cache and its {@code CachedToken} record are private to the
 * library.
 */
public final class SeededSonosToken {

    private SeededSonosToken() {
    }

    @SuppressWarnings("unchecked")
    public static void seed(SonosClient client, String refreshToken, String accessToken) {
        try {
            Field cacheField = SonosClient.class.getDeclaredField("tokenCache");
            cacheField.setAccessible(true);
            Map<String, Object> cache = (Map<String, Object>) cacheField.get(client);

            Class<?> cachedToken = Class.forName("org.gregochr.sonos.SonosClient$CachedToken");
            Constructor<?> ctor = cachedToken.getDeclaredConstructor(String.class, Instant.class);
            ctor.setAccessible(true);
            cache.put(refreshToken, ctor.newInstance(accessToken, Instant.now().plusSeconds(3600)));
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("sonos-java-client's token cache changed shape — update SeededSonosToken", e);
        }
    }
}
