package org.gregochr.liminal;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The scheduling store on the PostgreSQL image that compose runs. It needs Docker: without it a developer's build
 * skips these, and a build in CI fails.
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
        return List.of("--spring.datasource.url=" + url,
            "--spring.datasource.driver-class-name=org.postgresql.Driver",
            "--spring.datasource.username=" + postgres.getUsername(),
            "--spring.datasource.password=" + postgres.getPassword(),
            "--spring.jpa.database-platform=org.hibernate.dialect.PostgreSQLDialect",
            "--spring.quartz.properties.org.quartz.jobStore.driverDelegateClass="
                + "org.quartz.impl.jdbcjobstore.PostgreSQLDelegate");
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
