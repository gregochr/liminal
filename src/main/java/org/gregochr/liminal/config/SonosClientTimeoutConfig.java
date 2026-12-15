package org.gregochr.liminal.config;

import lombok.extern.slf4j.Slf4j;
import org.gregochr.sonos.LiminalSonosClientFactory;
import org.gregochr.sonos.LiminalSonosClient;
import org.gregochr.sonos.model.SonosClientConfig;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

/**
 * Replaces the autoconfigured {@code SonosClient} with one whose HTTP calls time out.
 *
 * <p>sonos-java-client's {@code SonosAutoConfiguration} declares its {@code SonosClient} bean
 * {@code @ConditionalOnMissingBean}, so defining one here cleanly wins — no bean-override
 * flags, no ordering games.
 *
 * <p>Timeouts are shorter than the general {@code RestTemplate} in
 * {@link RestTemplateConfig} because of when these calls happen. A wake ramp adjusts volume
 * on a schedule; a Sonos call that has not answered within a few seconds has already missed
 * its step, and waiting longer only delays the ones behind it. Failing fast lets the circuit
 * breaker and the retry above it do their job — and, since defect #2, lets the user actually
 * be told.
 */
@Configuration
@Slf4j
public class SonosClientTimeoutConfig {

    static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
    static final Duration READ_TIMEOUT = Duration.ofSeconds(10);

    /** Builds the Sonos client on a {@link RestTemplate} with finite connect and read timeouts. */
    @Bean
    public LiminalSonosClient sonosClient(SonosClientConfig config, RestTemplateBuilder builder) {
        log.info("Sonos HTTP client configured with connect={}s, read={}s (library default is infinite)",
                CONNECT_TIMEOUT.toSeconds(), READ_TIMEOUT.toSeconds());

        return LiminalSonosClientFactory.withRestTemplate(config, builder
                .connectTimeout(CONNECT_TIMEOUT)
                .readTimeout(READ_TIMEOUT)
                .build());
    }
}
