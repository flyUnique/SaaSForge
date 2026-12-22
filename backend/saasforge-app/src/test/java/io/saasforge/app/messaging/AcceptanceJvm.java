package io.saasforge.app.messaging;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.BufferedWriter;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** Owns one real killable test JVM and its isolated configuration, commands and evidence. */
final class AcceptanceJvm implements AutoCloseable {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final Path directory;
    private final Process process;
    private BufferedWriter commands;

    AcceptanceJvm(Path evidence, Class<?> main, Properties settings, int heapMb) throws Exception {
        directory = evidence.resolve("process-" + UUID.randomUUID());
        Files.createDirectories(directory);
        Properties properties = new Properties();
        properties.putAll(settings);
        Map.of("SPRING_KAFKA_LISTENER_ACK_MODE", "spring.kafka.listener.ack-mode",
                "SPRING_KAFKA_LISTENER_LOG_CONTAINER_CONFIG", "spring.kafka.listener.log-container-config")
                .forEach((environment, property) -> {
                    String value = System.getenv(environment);
                    if (value != null) {
                        properties.setProperty(property, value);
                    }
                });
        try (var output = Files.newOutputStream(directory.resolve("application.properties"))) {
            properties.store(output, "Ephemeral test resource credentials; never commit this file");
        }
        String classpath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        var builder = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-Xmx" + heapMb + "m", "-cp", classpath, main.getName(), directory.toString())
                .redirectErrorStream(true).redirectOutput(directory.resolve("application.log").toFile());
        // The child must not inherit provider credentials, service profiles or resource overrides.
        Set<String> allowed = Set.of("PATH", "LANG", "LC_ALL", "TZ", "TMPDIR");
        builder.environment().keySet().removeIf(name -> !allowed.contains(name));
        process = builder.start();
        try {
            commands = new BufferedWriter(new OutputStreamWriter(process.getOutputStream(), StandardCharsets.UTF_8));
            await().atMost(Duration.ofSeconds(120)).until(() -> {
                assertAlive();
                return Files.exists(directory.resolve("ready"));
            });
        } catch (Exception | AssertionError failure) {
            try {
                close();
            } catch (Exception | AssertionError cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    long pid() {
        return process.pid();
    }

    JsonNode command(String... parts) throws Exception {
        String id = UUID.randomUUID().toString();
        commands.write(id + "\t" + String.join("\t", parts) + "\n");
        commands.flush();
        Path response = directory.resolve(id + ".json");
        await().atMost(Duration.ofSeconds(45)).until(() -> {
            assertAlive();
            return Files.exists(response);
        });
        JsonNode json = JSON.readTree(Files.readString(response));
        assertThat(json.has("error")).as("process command %s: %s", parts[0], json).isFalse();
        return json;
    }

    private void assertAlive() throws Exception {
        if (!process.isAlive()) {
            throw new IllegalStateException("acceptance JVM exited " + process.exitValue() + ": "
                    + Files.readString(directory.resolve("application.log")));
        }
    }

    @Override
    public void close() throws Exception {
        if (process.isAlive()) {
            process.destroyForcibly();
            assertThat(process.waitFor(20, TimeUnit.SECONDS)).as("SIGKILL must terminate the old JVM").isTrue();
            assertThat(process.isAlive()).isFalse();
        }
        if (commands != null) {
            commands.close();
            commands = null;
        }
    }
}
