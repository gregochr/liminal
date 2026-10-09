package org.gregochr.sonos;

import org.gregochr.sonos.model.SonosClientConfig;
import org.gregochr.sonos.model.SonosCredentials;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.web.client.RestTemplate;
import com.fasterxml.jackson.core.JacksonException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;

import java.util.List;

/**
 * A {@link SonosClient} that can tell "the speaker said no" from "the call failed".
 *
 * <p><strong>This class is deliberately in {@code org.gregochr.sonos}, for the same reason as
 * {@link LiminalSonosClientFactory}</strong>: it needs {@code resolveGroupIds},
 * {@code authBearerHeaders} and {@code getRestTemplate}, all package-private.
 *
 * <p>{@code SonosClient.isPlaying} and {@code SonosClient.getVolume} wrap their HTTP call in
 * {@code catch (Exception)} and return {@code false} / {@code 0}. To a caller those are
 * indistinguishable from real answers, which does two kinds of damage:
 *
 * <ul>
 *   <li>The {@code sonos} circuit breaker sees a normal return, records a success, and never
 *       opens however badly the status endpoint is failing.</li>
 *   <li>A sleep-ramp verification poll reads a transient API error as "playback has stopped"
 *       and restarts the music from the top, at whatever volume the ramp has reached.</li>
 * </ul>
 *
 * <p>The two methods here repeat those reads without the catch. They throw on any transport
 * failure, HTTP error status or unreadable body, and return a value only when Sonos actually
 * answered. The write methods ({@code startStream}, {@code setVolume}, {@code pause}) are
 * {@code void} and already throw, so they are not touched.
 *
 * <p>Behaviour is otherwise identical to the library's, including the one deliberate
 * non-error: if the devices resolve to no group, {@code isPlaying} is {@code false}. That is
 * a successful answer from Sonos (no such group is playing), not a failure to get one.
 *
 * <p><strong>Delete this</strong> once sonos-java-client's read methods stop swallowing — the
 * library is first-party, so that is the better long-term fix. Until then, if a future
 * release renames {@code resolveGroupIds} or {@code authBearerHeaders}, this file stops
 * compiling rather than silently reverting to swallowed errors.
 */
public class LiminalSonosClient extends SonosClient {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    LiminalSonosClient(SonosClientConfig config, RestTemplate restTemplate) {
        super(config, restTemplate);
    }

    /**
     * @return {@code true} if the group is playing or buffering, {@code false} if Sonos
     *         reported any other state
     * @throws RuntimeException if Sonos could not be asked, or its answer carried no state
     */
    public boolean isPlayingOrThrow(List<String> deviceIds, SonosCredentials credentials) {
        List<String> groupIds = resolveGroupIds(deviceIds, credentials);
        if (groupIds.isEmpty()) {
            return false;
        }
        JsonNode body = get("/groups/" + groupIds.get(0) + "/playback", credentials);
        JsonNode state = body.get("playbackState");
        if (state == null || state.asText("").isBlank()) {
            throw new SonosReadException("Sonos playback response carried no playbackState");
        }
        String playbackState = state.asText();
        return "PLAYBACK_STATE_PLAYING".equals(playbackState) || "PLAYBACK_STATE_BUFFERING".equals(playbackState);
    }

    /**
     * @return the group volume, 0-100
     * @throws RuntimeException if Sonos could not be asked, or its answer carried no volume
     */
    public int getVolumeOrThrow(List<String> deviceIds, SonosCredentials credentials) {
        List<String> groupIds = resolveGroupIds(deviceIds, credentials);
        if (groupIds.isEmpty()) {
            return 0;
        }
        JsonNode body = get("/groups/" + groupIds.get(0) + "/groupVolume", credentials);
        JsonNode volume = body.get("volume");
        if (volume == null || !volume.isNumber()) {
            throw new SonosReadException("Sonos groupVolume response carried no volume");
        }
        return volume.asInt();
    }

    private JsonNode get(String path, SonosCredentials credentials) {
        HttpEntity<Void> request = new HttpEntity<>(authBearerHeaders(credentials.refreshToken()));
        String body = getRestTemplate()
                .exchange(API_BASE + path, HttpMethod.GET, request, String.class)
                .getBody();
        if (body == null || body.isBlank()) {
            throw new SonosReadException("Sonos returned an empty body for a group read");
        }
        // Jackson 2's readTree(String) throws a checked JacksonException where Jackson 3's did
        // not. Translated rather than declared: every caller of this class is a circuit-broken
        // read whose contract is "throw SonosReadException on anything unusable", and a
        // malformed body is exactly that — a read that cannot be trusted, which the breaker
        // must record as a failure rather than a usable zero.
        try {
            return JSON.readTree(body);
        } catch (JacksonException e) {
            throw new SonosReadException("Sonos returned an unparseable body for a group read", e);
        }
    }
}
