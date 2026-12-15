package org.gregochr.sonos;

import org.gregochr.sonos.model.SonosClientConfig;
import org.springframework.web.client.RestTemplate;

/**
 * Builds a {@link SonosClient} with a caller-supplied {@link RestTemplate}.
 *
 * <p><strong>This class is deliberately in {@code org.gregochr.sonos}, which is not our
 * package.</strong> That is the whole point, and it is not an accident to be tidied away.
 *
 * <p>{@code SonosClient} has two constructors. The public one takes only a
 * {@code SonosClientConfig} and internally does {@code new RestTemplate()} — a
 * {@code SimpleClientHttpRequestFactory} with <em>infinite</em> connect and read timeouts.
 * The constructor that accepts a configured {@code RestTemplate} is package-private, so
 * {@code SonosAutoConfiguration} uses the public one and nothing outside this package can
 * pass timeouts in.
 *
 * <p>Infinite timeouts are unacceptable here. A TCP black-hole to {@code api.ws.sonos.com}
 * at 07:00 hangs the Quartz worker thread forever: the alarm neither plays nor fails, so
 * nothing retries and nothing notifies. The circuit breaker cannot help either — its
 * slow-call detection only records calls that eventually <em>return</em>.
 *
 * <p><strong>Failure mode is safe.</strong> If a future sonos-java-client changes or removes
 * that constructor, this file stops compiling. It cannot silently revert to infinite timeouts.
 *
 * <p><strong>Delete this</strong> once sonos-java-client exposes a public constructor or
 * builder accepting a {@code RestTemplate}, and have {@code SonosClientTimeoutConfig} call
 * that instead. The library is first-party, so that is the better long-term fix; this exists
 * because the jar is vendored in {@code local-repo/} and changing it is a separate release.
 */
public final class LiminalSonosClientFactory {

    private LiminalSonosClientFactory() {
    }

    /** Builds a Sonos client that makes its calls through the given {@link RestTemplate}. */
    public static LiminalSonosClient withRestTemplate(SonosClientConfig config, RestTemplate restTemplate) {
        return new LiminalSonosClient(config, restTemplate);
    }
}
