package org.gregochr.liminal.support;

import tools.jackson.databind.json.JsonMapper;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The {@link JsonMapper} the running application serialises with, built by Spring Boot's own
 * {@link JacksonAutoConfiguration} rather than imitated.
 *
 * <p>A hand-built {@code new JsonMapper()} is not a stand-in: it sorts members by name and lacks the settings of
 * {@code application.yml}. Wire-format tests that exist to pin what the browser actually sends and receives must use
 * the mapper production uses, or they pin something else.
 *
 * <p>No web server or full application context is started - only the Jackson auto-configuration.
 */
public final class ProductionObjectMapper {

    private ProductionObjectMapper() {
    }

    public static JsonMapper create() {
        AtomicReference<JsonMapper> mapper = new AtomicReference<>();
        new ApplicationContextRunner()
                .withPropertyValues("spring.jackson.use-jackson2-defaults=" + shipped())
                .withConfiguration(AutoConfigurations.of(JacksonAutoConfiguration.class))
                .run(context -> mapper.set(context.getBean(JsonMapper.class)));
        return mapper.get();
    }

    /** The setting as {@code application.yml} ships it. */
    private static Object shipped() {
        try {
            return new YamlPropertySourceLoader()
                    .load("application", new ClassPathResource("application.yml")).getFirst()
                    .getProperty("spring.jackson.use-jackson2-defaults");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
