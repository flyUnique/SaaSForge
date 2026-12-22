package io.saasforge.testsupport;

import com.github.dockerjava.api.exception.DockerException;
import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.PortBinding;
import com.github.dockerjava.api.model.Ports;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.ContainerLaunchException;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.sql.DriverManager;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

@EnabledOnOs(OS.MAC)
class LocalPostgresPortBindingIntegrationTest {
    private static final Pattern PORT_CONFLICT = Pattern.compile(
            "\\b(?:port (?:is )?already allocated|address already in use)\\b", Pattern.CASE_INSENSITIVE);

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void keepsJdbcOnTheOwnedDatabaseWhenAnotherContainerPublishesTheSameLoopbackPort(boolean sameCredentials)
            throws Exception {
        var factory = DockerClientFactory.instance();
        assumeTrue("unix".equals(factory.getTransportConfig().getDockerHost().getScheme()));
        assumeTrue("localhost".equals(factory.dockerHostIpAddress())
                || "127.0.0.1".equals(factory.dockerHostIpAddress()));
        try (var target = new PostgreSQLContainer("postgres:16-alpine")) {
            target.start();
            String expectedCluster = clusterInside(target);
            assertThat(clusterThroughJdbc(target)).isEqualTo(expectedCluster);
            String otherUser = sameCredentials ? "test" : "other_user";
            String otherDatabase = sameCredentials ? "test" : "other_database";
            try (var other = new GenericContainer<>("postgres:16-alpine")
                    .withEnv("POSTGRES_USER", otherUser)
                    .withEnv("POSTGRES_PASSWORD", sameCredentials ? "test" : "isolated-test-password")
                    .withEnv("POSTGRES_DB", otherDatabase)
                    .waitingFor(Wait.forLogMessage(".*database system is ready to accept connections.*\\s", 2))) {
                int port = target.getMappedPort(5432);
                other.withCreateContainerCmdModifier(command -> command.getHostConfig().withPortBindings(
                        new PortBinding(Ports.Binding.bindIpAndPort("127.0.0.1", port), new ExposedPort(5432))));
                try {
                    other.start();
                } catch (ContainerLaunchException failure) {
                    if (!isLoopbackPortConflict(failure, port)) {
                        throw failure;
                    }
                    // Docker may reject the duplicate binding instead of starting an unpublished container.
                    assertThat(clusterThroughJdbc(target)).isEqualTo(expectedCluster);
                    return;
                }
                String otherCluster = clusterInside(other, otherUser, otherDatabase);
                assertThat(otherCluster).isNotEqualTo(expectedCluster);

                // Same credentials would otherwise silently let schema setup run against the other database.
                assertThatCode(() -> assertThat(clusterThroughJdbc(target)).isEqualTo(expectedCluster))
                        .doesNotThrowAnyException();
                assertThat(clusterInside(other, otherUser, otherDatabase)).isEqualTo(otherCluster);
                assertThat(other.execInContainer("psql", "-U", otherUser, "-d", otherDatabase,
                        "-Atqc", "select count(*) from pg_tables where schemaname='public'").getStdout().trim())
                        .isEqualTo("0");
            }
        }
    }

    static boolean isLoopbackPortConflict(ContainerLaunchException failure, int port) {
        var endpoint = Pattern.compile("(?<![\\w.:])127\\.0\\.0\\.1:" + port + "(?![\\w.])");
        for (Throwable cause = failure.getCause(); cause != null; cause = cause.getCause()) {
            if (cause instanceof DockerException && cause.getMessage() != null
                    && endpoint.matcher(cause.getMessage()).find()
                    && PORT_CONFLICT.matcher(cause.getMessage()).find()) {
                return true;
            }
        }
        return false;
    }

    private static String clusterThroughJdbc(PostgreSQLContainer container) throws Exception {
        try (var connection = DriverManager.getConnection(container.getJdbcUrl(),
                container.getUsername(), container.getPassword());
             var statement = connection.createStatement();
             var rows = statement.executeQuery("select system_identifier::text from pg_control_system()")) {
            assertThat(rows.next()).isTrue();
            return rows.getString(1);
        }
    }

    private static String clusterInside(PostgreSQLContainer container) throws Exception {
        return clusterInside(container, container.getUsername(), container.getDatabaseName());
    }

    private static String clusterInside(GenericContainer<?> container, String username, String database) throws Exception {
        var result = container.execInContainer("psql", "-U", username, "-d", database,
                "-Atqc", "select system_identifier::text from pg_control_system()");
        assertThat(result.getExitCode()).isZero();
        return result.getStdout().trim();
    }
}
