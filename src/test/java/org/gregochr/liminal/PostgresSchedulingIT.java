package org.gregochr.liminal;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.BeanWrapperImpl;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.EnumerablePropertySource;
import org.springframework.core.io.ClassPathResource;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import javax.sql.DataSource;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The scheduling store on the PostgreSQL image that compose runs, with the connection timeouts that production runs
 * with, read from its file. It needs Docker: without it a developer's build skips these, and a build in CI fails.
 */
class PostgresSchedulingIT extends SchedulingBreakageContract {

    private static final Logger LOG = LoggerFactory.getLogger(PostgresSchedulingIT.class);
    private static final Set<String> CREATED = new HashSet<>();
    private static PostgreSQLContainer<?> postgres;

    @BeforeAll
    static void startPostgres() throws IOException {
        if (!DockerClientFactory.instance().isDockerAvailable()) {
            String needed = "Docker is not running, so the PostgreSQL tests cannot run";
            if (System.getenv("CI") != null) {
                throw new IllegalStateException(needed);
            }
            LOG.warn("SKIPPED: {}", needed);
            Assumptions.abort(needed);
        }
        postgres = new PostgreSQLContainer<>(
            DockerImageName.parse(composeImage()).asCompatibleSubstituteFor("postgres"));
        postgres.start();
    }

    @AfterAll
    static void stopPostgres() {
        if (postgres != null) {
            postgres.stop();
        }
    }

    private static String composeImage() throws IOException {
        return Files.readAllLines(Path.of("docker-compose.yml")).stream()
            .map(String::strip)
            .filter(line -> line.startsWith("image: postgres:"))
            .map(line -> line.substring("image: ".length()))
            .findFirst().orElseThrow();
    }

    @Override
    List<String> database(String name) {
        create(name);
        String url = postgres.getJdbcUrl().replace("/" + postgres.getDatabaseName(), "/" + name);
        return Stream.concat(Stream.of("--spring.datasource.url=" + url,
            "--spring.datasource.driver-class-name=org.postgresql.Driver",
            "--spring.datasource.username=" + postgres.getUsername(),
            "--spring.datasource.password=" + postgres.getPassword(),
            "--spring.jpa.database-platform=org.hibernate.dialect.PostgreSQLDialect",
            "--spring.quartz.properties.org.quartz.jobStore.driverDelegateClass="
                + "org.quartz.impl.jdbcjobstore.PostgreSQLDelegate"), productionPool()).toList();
    }

    /** What production sets on its pool of connections, as arguments. */
    private static Stream<String> productionPool() {
        try {
            EnumerablePropertySource<?> production = (EnumerablePropertySource<?>) new YamlPropertySourceLoader()
                .load("production", new ClassPathResource("application-prod.yml")).getFirst();
            return Arrays.stream(production.getPropertyNames())
                .filter(name -> name.startsWith("spring.datasource.hikari."))
                .map(name -> "--" + name + "=" + production.getProperty(name));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Test
    void theAppUnderTestRunsWithTheTimeoutsOfProduction() {
        try (ConfigurableApplicationContext app = start("timeouts")) {
            // Read as a bean's properties: the pool's own type is no dependency of this project.
            BeanWrapperImpl pool = new BeanWrapperImpl(app.getBean(DataSource.class));
            Properties driver = (Properties) pool.getPropertyValue("dataSourceProperties");

            assertThat(pool.getPropertyValue("connectionTimeout")).isEqualTo(5000L);
            assertThat(driver.getProperty("connectTimeout")).isEqualTo("5");
            assertThat(driver.getProperty("socketTimeout")).isEqualTo("30");
        }
    }

    private static void create(String name) {
        if (!CREATED.add(name)) {
            return;
        }
        try (Connection connection = DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(),
                postgres.getPassword());
                Statement statement = connection.createStatement()) {
            statement.execute("CREATE DATABASE " + name);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    String refuseNewRows(String table) {
        return "ALTER TABLE " + table + " ADD CONSTRAINT no_new CHECK (1 = 0) NOT VALID";
    }
}
