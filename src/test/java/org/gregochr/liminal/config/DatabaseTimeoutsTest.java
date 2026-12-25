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

    /** Quartz is woken before an alarm's row is committed: this is how soon it looks again. Read from the file that
     * is shipped, not from an app under test, which could set it for itself. */
    @Test
    void quartzLooksAgainSoonAfterFindingNothing() throws IOException {
        assertThat(read("application.yml")
            .getProperty("spring.quartz.properties.org.quartz.scheduler.idleWaitTime")).isEqualTo(2000);
    }

    @Test
    void aConnectionIsWaitedForBrieflyAndASilentOneGivenUp() throws IOException {
        assertThat(read("application.yml").getProperty("spring.datasource.hikari.connection-timeout"))
            .isEqualTo(3000);
        PropertySource<?> production = read("application-prod.yml");
        assertThat(production.getProperty("spring.datasource.hikari.data-source-properties.connectTimeout"))
            .isEqualTo(5);
        assertThat(production.getProperty("spring.datasource.hikari.data-source-properties.socketTimeout"))
            .isEqualTo(30);
        assertThat(production.getProperty("spring.datasource.hikari.connection-timeout")).isEqualTo(5000);
    }
}
