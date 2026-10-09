package org.gregochr.liminal.support;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.util.concurrent.atomic.AtomicReference;

/**
 * The {@link ObjectMapper} the running application serialises with, built by Spring Boot's own
 * {@link JacksonAutoConfiguration} rather than imitated.
 *
 * <p>A hand-built Jackson 2 {@code new ObjectMapper()} is not a stand-in. It has no java.time
 * support, so it throws on {@code Alarm}'s {@code LocalTime} and {@code LocalDate}; and it
 * writes dates as arrays unless {@code WRITE_DATES_AS_TIMESTAMPS} is turned off. Wire-format
 * tests that exist to pin what the browser actually sends and receives must use the mapper
 * production uses, or they pin something else.
 *
 * <p>No web server or full application context is started - only the Jackson auto-configuration.
 */
public final class ProductionObjectMapper {

    private ProductionObjectMapper() {
    }

    public static ObjectMapper create() {
        AtomicReference<ObjectMapper> mapper = new AtomicReference<>();
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(JacksonAutoConfiguration.class))
                .run(context -> mapper.set(context.getBean(ObjectMapper.class)));
        return mapper.get();
    }
}
