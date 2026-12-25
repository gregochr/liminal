package org.gregochr.liminal;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.testcontainers.DockerClientFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The database of docker-compose.yml itself, under a project name of its own: what is written is still there after the
 * container is made again, and a volume left by PostgreSQL 16 stops it with an error without being harmed.
 */
class ComposeDatabaseIT {

    private static final Logger LOG = LoggerFactory.getLogger(ComposeDatabaseIT.class);

    /** The major that compose ran before, only to make a volume as it left one. */
    private static final String OLD_IMAGE =
        "postgres:16-alpine@sha256:38fc304aa5b136f221507ef048367b45c83eb46f171b72bb944de128966a79d6";

    private final String project = "liminal-it-" + UUID.randomUUID().toString().substring(0, 8);
    private final String volume = project + "_liminal-pgdata-home-control";
    private final String oldContainer = project + "-old";

    @BeforeEach
    void needsDocker() {
        if (!DockerClientFactory.instance().isDockerAvailable()) {
            String needed = "Docker is not running, so the compose database test cannot run";
            if (System.getenv("CI") != null) {
                throw new IllegalStateException(needed);
            }
            LOG.warn("SKIPPED: {}", needed);
            Assumptions.abort(needed);
        }
    }

    @AfterEach
    void removeWhatWasMade() throws Exception {
        if (DockerClientFactory.instance().isDockerAvailable()) {
            run("docker", "rm", "--force", "--volumes", oldContainer);
            compose("down", "--volumes");
            run("docker", "volume", "rm", "--force", volume);
        }
    }

    @Test
    void whatIsWrittenOutlivesTheContainer() throws Exception {
        up();
        awaitReady("compose", "exec", "-T", "db");
        query("CREATE TABLE kept (word text); INSERT INTO kept VALUES ('still here')");

        succeed(compose("down"));
        up();
        awaitReady("compose", "exec", "-T", "db");

        assertThat(query("SELECT word FROM kept")).isEqualTo("still here");
    }

    @Test
    void aVolumeOfTheOldMajorStopsItAndIsNotHarmed() throws Exception {
        startOld();
        succeed(run("docker", "exec", oldContainer, "psql", "-U", "liminal", "-d", "liminal", "-c",
            "CREATE TABLE kept (word text); INSERT INTO kept VALUES ('from 16')"));
        succeed(run("docker", "stop", oldContainer));
        succeed(run("docker", "rm", oldContainer));

        up();
        await(() -> compose("logs", "db"), logs -> logs.output().contains("there appears to be PostgreSQL data in"));
        succeed(compose("down"));

        startOld();
        Result kept = run("docker", "exec", oldContainer, "psql", "-U", "liminal", "-d", "liminal", "-tAc",
            "SELECT word FROM kept");
        succeed(kept);
        assertThat(kept.output().strip()).isEqualTo("from 16");
    }

    /** Runs the old major on the volume, mounted where compose mounted it then. */
    private void startOld() throws Exception {
        succeed(run("docker", "run", "--detach", "--name", oldContainer,
            "--env", "POSTGRES_USER=liminal", "--env", "POSTGRES_DB=liminal", "--env", "POSTGRES_PASSWORD=throwaway",
            "--volume", volume + ":/var/lib/postgresql/data", OLD_IMAGE));
        awaitReady("exec", oldContainer);
    }

    private void up() throws Exception {
        succeed(compose("up", "--detach", "db"));
    }

    /** Over TCP, which the temporary server of a first start does not listen on. */
    private void awaitReady(String... exec) throws Exception {
        List<String> command = new ArrayList<>(Arrays.asList(exec));
        command.addAll(List.of("pg_isready", "-h", "127.0.0.1", "-U", "liminal"));
        await(() -> "compose".equals(command.getFirst())
            ? compose(command.subList(1, command.size()).toArray(String[]::new))
            : run(prefixed("docker", command)), result -> result.exit() == 0);
    }

    private String query(String sql) throws Exception {
        Result result = compose("exec", "-T", "db", "psql", "-U", "liminal", "-d", "liminal", "-v", "ON_ERROR_STOP=1",
            "-qtAc", sql);
        succeed(result);
        return result.output().strip();
    }

    private Result compose(String... arguments) throws IOException, InterruptedException {
        List<String> command = new ArrayList<>(List.of("compose", "--file",
            Path.of("docker-compose.yml").toAbsolutePath().toString(), "--project-name", project));
        command.addAll(Arrays.asList(arguments));
        return run(prefixed("docker", command));
    }

    private static String[] prefixed(String first, List<String> rest) {
        List<String> command = new ArrayList<>(List.of(first));
        command.addAll(rest);
        return command.toArray(String[]::new);
    }

    private record Result(int exit, String output) {
    }

    /** Runs a command with throwaway values for what compose.yml requires. */
    private static Result run(String... command) throws IOException, InterruptedException {
        Path log = Files.createTempFile("compose-it", ".log");
        try {
            ProcessBuilder builder = new ProcessBuilder(command).redirectErrorStream(true)
                .redirectOutput(log.toFile());
            builder.environment().put("DB_PASSWORD", "throwaway");
            builder.environment().put("JWT_SECRET", "throwaway");
            builder.environment().put("LIMINAL_SUBNET", "10.231.77.0/24");
            builder.environment().put("LIMINAL_GATEWAY", "10.231.77.1");
            Process process = builder.start();
            if (!process.waitFor(5, TimeUnit.MINUTES)) {
                process.destroyForcibly();
                throw new IllegalStateException("No end to " + String.join(" ", command));
            }
            return new Result(process.exitValue(), Files.readString(log, StandardCharsets.UTF_8));
        } finally {
            Files.delete(log);
        }
    }

    private static void succeed(Result result) {
        assertThat(result.exit()).as(result.output()).isZero();
    }

    private interface Command {
        Result run() throws IOException, InterruptedException;
    }

    private static void await(Command command, Predicate<Result> done) throws Exception {
        Instant deadline = Instant.now().plus(Duration.ofMinutes(2));
        Result result = command.run();
        while (!done.test(result)) {
            assertThat(Instant.now()).as(result.output()).isBefore(deadline);
            Thread.sleep(500);
            result = command.run();
        }
    }
}
