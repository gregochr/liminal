package org.gregochr.liminal.session;

import org.gregochr.liminal.LiminalApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.support.GenericApplicationContext;

import javax.sql.DataSource;
import java.net.URI;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Clock;
import java.util.UUID;

/** The whole app over one in-memory database, which outlasts the app being closed and started again. */
final class EndToEndApp {

    private final String database = "e" + UUID.randomUUID().toString().replace("-", "");
    private final Clock clock;
    private final SessionPorts ports;
    private final URI sonosUrl;
    private final URI hueUrl;
    private volatile boolean databaseDown;
    private ConfigurableApplicationContext context;

    EndToEndApp(Clock clock, SessionPorts ports, URI sonosUrl, URI hueUrl) {
        this.clock = clock;
        this.ports = ports;
        this.sonosUrl = sonosUrl;
        this.hueUrl = hueUrl;
    }

    void start() {
        start(0);
    }

    void start(int port) {
        context = new SpringApplicationBuilder(LiminalApplication.class)
            .profiles("test")
            .initializers(started -> EndToEndStandIns.register((GenericApplicationContext) started, clock, ports,
                () -> databaseDown))
            .run("--server.port=" + port, "--liminal.timezone=UTC", "--spring.jpa.hibernate.ddl-auto=update",
                "--spring.datasource.url=jdbc:h2:mem:" + database + ";DB_CLOSE_DELAY=-1",
                "--spring.quartz.scheduler-name=" + database,
                "--home-control.sonos-url=" + sonosUrl, "--home-control.hue-url=" + hueUrl);
    }

    void close() {
        context.close();
    }

    void databaseDown(boolean down) {
        databaseDown = down;
    }

    <T> T bean(Class<T> type) {
        return context.getBean(type);
    }

    int port() {
        return context.getEnvironment().getRequiredProperty("local.server.port", Integer.class);
    }

    void sql(String statement) {
        try (Connection connection = bean(DataSource.class).getConnection();
                PreparedStatement prepared = connection.prepareStatement(statement)) {
            prepared.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }
}
