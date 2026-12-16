package org.gregochr.liminal.config;

import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestTemplate;

import java.time.Duration;

/** Provides the shared {@link RestTemplate}, built with explicit timeouts. */
@Configuration
public class RestTemplateConfig {

    /** Builds the shared {@link RestTemplate} with connect and read timeouts, so no outbound call can hang forever. */
    @Bean
    public RestTemplate restTemplate(RestTemplateBuilder builder) {
        return builder
                .connectTimeout(Duration.ofSeconds(10))
                .readTimeout(Duration.ofSeconds(30))
                .build();
    }
}
