package org.gregochr.liminal.config;

import gregochr.hue.client.HueBridgeClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;
import java.net.http.HttpClient;
import java.security.cert.X509Certificate;
import java.time.Duration;

/**
 * Builds {@link HueBridgeClient} instances whose connections cannot hang.
 *
 * <p>{@code HueBridgeClient.create(ip, appKey)} builds
 * {@code HttpClient.newBuilder().sslContext(trustAll).build()} with <strong>no connect
 * timeout</strong>. On a LAN the common failure is not a refused connection but an absent
 * host — the bridge picks up a new DHCP lease, or is powered off — and connecting to an
 * address nobody answers blocks for the OS-level TCP timeout, which can exceed a minute.
 *
 * <p>That matters because Hue calls sit inline in the wake ramp: {@code AlarmJob} calls
 * {@code setOn} and {@code setBrightness} between volume steps, synchronously. A stalled Hue
 * call does not merely lose the lights, it drags out the ramp that is supposed to be waking
 * someone up.
 *
 * <p>The library's public three-argument constructor accepts an {@code HttpClient}, so unlike
 * the Sonos case this needs no tricks — just the same trust-all SSL context Hue bridges
 * require for their self-signed certificates, plus a connect timeout.
 *
 * <p><strong>Connect timeout only.</strong> {@code java.net.http} has no client-level read
 * timeout; that has to be set per request, and the requests are built inside the library. A
 * bridge that accepts a connection and then never answers is bounded by
 * {@code HueService.callWithTimeout} instead.
 */
@Component
@Slf4j
public class HueClientFactory {

    static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(3);

    public HueBridgeClient create(String bridgeIp, String appKey) {
        return new HueBridgeClient(bridgeIp, appKey, httpClient());
    }

    private HttpClient httpClient() {
        try {
            SSLContext ssl = SSLContext.getInstance("TLS");
            ssl.init(null, new TrustManager[]{TRUST_ALL}, null);
            return HttpClient.newBuilder()
                    .sslContext(ssl)
                    .connectTimeout(CONNECT_TIMEOUT)
                    .build();
        } catch (Exception e) {
            // Matches the library's own behaviour rather than inventing a new failure mode.
            throw new IllegalStateException("Could not build Hue HTTP client", e);
        }
    }

    /**
     * Hue bridges present self-signed certificates, so the library trusts all of them. This
     * reproduces that rather than changing it — tightening bridge TLS is a separate decision
     * and belongs with the library, not smuggled into a timeout fix.
     */
    private static final X509TrustManager TRUST_ALL = new X509TrustManager() {
        @Override public void checkClientTrusted(X509Certificate[] chain, String authType) { }
        @Override public void checkServerTrusted(X509Certificate[] chain, String authType) { }
        @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
    };
}
