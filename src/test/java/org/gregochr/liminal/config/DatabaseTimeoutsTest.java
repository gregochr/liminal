package org.gregochr.liminal.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;

/** A database that stops answering must not keep a person who is pressing Stop waiting for ever. */
class DatabaseTimeoutsTest {

    private static PropertySource<?> read(String file) throws IOException {
        return new YamlPropertySourceLoader().load(file, new ClassPathResource(file)).getFirst();
    }

    @Test
    void aConnectionIsWaitedForBrieflyAndASilentOneGivenUp() throws IOException {
        assertThat(read("application.yml").getProperty("spring.datasource.hikari.connection-timeout"))
            .isEqualTo(3000);
        PropertySource<?> production = read("application-prod.yml");
        assertThat(production.getProperty("spring.datasource.hikari.data-source-properties.connectTimeout"))
            .isEqualTo(3);
        assertThat(production.getProperty("spring.datasource.hikari.data-source-properties.socketTimeout"))
            .isEqualTo(10);
    }
}
