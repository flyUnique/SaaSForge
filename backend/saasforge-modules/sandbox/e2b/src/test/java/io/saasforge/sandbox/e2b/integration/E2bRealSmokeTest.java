package io.saasforge.sandbox.e2b.integration;

import io.saasforge.sandbox.e2b.E2bConnectRpcTransport;
import io.saasforge.sandbox.e2b.E2bControlModels.E2bControlSession;
import io.saasforge.sandbox.e2b.E2bControlModels.E2bCreateCommand;
import io.saasforge.sandbox.e2b.E2bControlModels.E2bRestoreCommand;
import io.saasforge.sandbox.e2b.E2bControlModels.E2bSnapshot;
import io.saasforge.sandbox.e2b.E2bEndpointResolver;
import io.saasforge.sandbox.e2b.E2bFilesystemConnectClient;
import io.saasforge.sandbox.e2b.E2bProcessConnectClient;
import io.saasforge.sandbox.e2b.GeneratedE2bControlPlaneClient;
import io.saasforge.sandbox.e2b.GeneratedE2bEnvdRestClient;
import filesystem.FilesystemOuterClass;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import process.ProcessOuterClass;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

@Tag("e2b-real-smoke")
class E2bRealSmokeTest {

    private static final String ENABLED_PROPERTY = "saasforge.sandbox.e2b.real-smoke.enabled";
    private static final String GROUPS_PROPERTY = "groups";
    private static final String INCLUDED_TAGS_PROPERTY = "junit.jupiter.tags";
    private static final String API_KEY_ENV = "E2B_REAL_SMOKE_API_KEY";
    private static final String TEMPLATE_ENV = "E2B_REAL_SMOKE_TEMPLATE_ID";
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(30);
    private static final int MAX_MESSAGE_BYTES = 64 * 1024 * 1024;

    @Test
    void realSmokeRequiresProfileAndExplicitFlag() {
        assertThat(isEnabled(new Properties())).isFalse();
    }

    @Test
    void skippedUnlessExplicitlyEnabled() {
        assumeTrue(isEnabled(System.getProperties()) || Boolean.parseBoolean(System.getenv("E2B_REAL_TEST")),
                "E2B real smoke is disabled by default");
        String apiKey = firstEnvironment(API_KEY_ENV, "E2B_API_KEY");
        String templateId = firstEnvironment(TEMPLATE_ENV, "E2B_TEMPLATE_ID");
        assumeTrue(apiKey != null,
                "E2B real smoke requires E2B_REAL_SMOKE_API_KEY");
        assumeTrue(templateId != null,
                "E2B real smoke requires E2B_REAL_SMOKE_TEMPLATE_ID");

        runOfficialSmoke(apiKey, templateId);
    }

    static boolean isEnabled(Properties properties) {
        boolean flag = Boolean.parseBoolean(properties.getProperty(ENABLED_PROPERTY, "false"));
        return flag && selectedTags(properties).contains("e2b-real-smoke");
    }

    private static Set<String> selectedTags(Properties properties) {
        return Arrays.stream((
                properties.getProperty(GROUPS_PROPERTY, "")
                        + ","
                        + properties.getProperty(INCLUDED_TAGS_PROPERTY, "")
        ).split(","))
                .map(String::trim)
                .filter(value -> !value.isBlank())
                .collect(Collectors.toUnmodifiableSet());
    }

    private static void runOfficialSmoke(String apiKey, String templateId) {
        Clock clock = Clock.systemUTC();
        E2bEndpointResolver endpoints = new E2bEndpointResolver(URI.create("https://api.e2b.app"));
        GeneratedE2bControlPlaneClient control = new GeneratedE2bControlPlaneClient(
                endpoints.controlBaseUri(), apiKey, REQUEST_TIMEOUT, MAX_MESSAGE_BYTES, clock);
        E2bConnectRpcTransport transport = new E2bConnectRpcTransport(
                REQUEST_TIMEOUT, MAX_MESSAGE_BYTES, clock, false);
        E2bProcessConnectClient process = new E2bProcessConnectClient(transport);
        E2bFilesystemConnectClient filesystem = new E2bFilesystemConnectClient(transport);
        GeneratedE2bEnvdRestClient envd = new GeneratedE2bEnvdRestClient(
                REQUEST_TIMEOUT, MAX_MESSAGE_BYTES, clock, false);
        String attempt = "saasforge-real-smoke-" + UUID.randomUUID();
        E2bControlSession primary = null;
        E2bControlSession restored = null;
        try {
            Instant deadline = clock.instant().plus(Duration.ofMinutes(3));
            primary = control.create(new E2bCreateCommand(
                    templateId, Duration.ofMinutes(15), Map.of("saasforge.real-smoke", attempt), deadline));
            E2bConnectRpcTransport.Endpoint endpoint = dataEndpoint(endpoints, primary);
            assertThat(envd.health(endpoint, deadline)).isTrue();

            byte[] content = "e2b-real-smoke".getBytes(StandardCharsets.UTF_8);
            filesystem.mkdir(endpoint, "/workspace/saasforge-smoke", deadline);
            FilesystemOuterClass.CreateWatcherResponse watcher = filesystem.createWatcher(
                    endpoint, "/workspace/saasforge-smoke", true, deadline);
            envd.write(endpoint, "/workspace/saasforge-smoke/input.txt", content, deadline);
            assertThat(envd.read(endpoint, "/workspace/saasforge-smoke/input.txt", deadline)).isEqualTo(content);
            assertThat(filesystem.stat(endpoint, "/workspace/saasforge-smoke/input.txt", deadline).getEntry().getSize())
                    .isEqualTo(content.length);
            assertThat(filesystem.list(endpoint, "/workspace/saasforge-smoke", 1, deadline).getEntriesCount())
                    .isPositive();
            assertThat(awaitWatcherEvent(filesystem, endpoint, watcher.getWatcherId(), clock)).isTrue();
            filesystem.removeWatcher(endpoint, watcher.getWatcherId(), deadline);

            int pid = startPty(process, endpoint, deadline);
            process.resize(endpoint, pid, 100, 32, deadline);
            process.sendInput(endpoint, pid, "verified\n".getBytes(StandardCharsets.UTF_8), true, deadline);
            process.closeStdin(endpoint, pid, deadline);
            process.connect(endpoint, pid, deadline);
            assertThat(envd.read(endpoint, "/workspace/saasforge-smoke/pty.txt", deadline))
                    .isEqualTo("verified\n".getBytes(StandardCharsets.UTF_8));

            startHttpServer(process, endpoint, deadline);
            assertThat(readExposedPort(endpoints, primary, 18080, clock)).isEqualTo(content);
            assertThat(control.metrics(primary.sandboxId(), deadline).dimensions()).containsKey("available");

            E2bSnapshot snapshot = control.createSnapshot(primary.sandboxId(), attempt, deadline);
            control.pause(primary.sandboxId(), deadline);
            primary = control.resume(primary.sandboxId(), deadline);
            assertThat(primary.sandboxId()).isNotBlank();

            restored = control.restoreSnapshot(new E2bRestoreCommand(
                    snapshot.id(), Duration.ofMinutes(15), Map.of("saasforge.real-smoke", attempt + "-restore"),
                    deadline));
            assertThat(envd.health(dataEndpoint(endpoints, restored), deadline)).isTrue();
        } finally {
            killQuietly(control, restored, clock);
            killQuietly(control, primary, clock);
        }
    }

    private static E2bConnectRpcTransport.Endpoint dataEndpoint(
            E2bEndpointResolver resolver,
            E2bControlSession session
    ) {
        String domain = session.domain().orElseThrow();
        return new E2bConnectRpcTransport.Endpoint(
                resolver.envd(session.sandboxId(), domain, "/"),
                session.sandboxId(), session.envdAccessToken().orElseThrow(),
                session.trafficAccessToken().orElseThrow());
    }

    private static int startPty(
            E2bProcessConnectClient process,
            E2bConnectRpcTransport.Endpoint endpoint,
            Instant deadline
    ) {
        List<ProcessOuterClass.StartResponse> events = process.start(
                endpoint, "sh", List.of("-lc", "read value; printf '%s\\n' \"$value\" > "
                        + "/workspace/saasforge-smoke/pty.txt"), "/workspace", Map.of(),
                true, 80, 24, "saasforge-real-smoke-pty", true, deadline);
        return events.stream()
                .filter(ProcessOuterClass.StartResponse::hasEvent)
                .map(ProcessOuterClass.StartResponse::getEvent)
                .filter(ProcessOuterClass.ProcessEvent::hasStart)
                .mapToInt(event -> event.getStart().getPid())
                .findFirst()
                .orElseThrow();
    }

    private static void startHttpServer(
            E2bProcessConnectClient process,
            E2bConnectRpcTransport.Endpoint endpoint,
            Instant deadline
    ) {
        assertThat(process.start(endpoint, "python3", List.of(
                        "-m", "http.server", "18080", "--directory", "/workspace/saasforge-smoke"),
                "/workspace", Map.of(), false, 80, 24,
                "saasforge-real-smoke-http", false, deadline)).isNotEmpty();
    }

    private static byte[] readExposedPort(
            E2bEndpointResolver resolver,
            E2bControlSession session,
            int port,
            Clock clock
    ) {
        URI uri = resolver.traffic(session.sandboxId(), session.domain().orElseThrow(), port, "/input.txt");
        HttpClient client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(REQUEST_TIMEOUT).build();
        RuntimeException last = null;
        for (int attempt = 0; attempt < 10; attempt++) {
            try {
                HttpRequest request = HttpRequest.newBuilder(uri)
                        .timeout(Duration.ofSeconds(10))
                        .header("E2B-Traffic-Access-Token", session.trafficAccessToken().orElseThrow())
                        .GET().build();
                HttpResponse<byte[]> response = client.send(request, HttpResponse.BodyHandlers.ofByteArray());
                if (response.statusCode() == 200) {
                    return response.body();
                }
                last = new IllegalStateException("E2B exposed port returned status " + response.statusCode());
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("E2B exposed port smoke was interrupted");
            } catch (java.io.IOException exception) {
                last = new IllegalStateException("E2B exposed port was not ready");
            }
            waitBriefly();
        }
        throw last == null ? new IllegalStateException("E2B exposed port was not ready") : last;
    }

    private static boolean awaitWatcherEvent(
            E2bFilesystemConnectClient filesystem,
            E2bConnectRpcTransport.Endpoint endpoint,
            String watcherId,
            Clock clock
    ) {
        for (int attempt = 0; attempt < 10; attempt++) {
            if (filesystem.watcherEvents(endpoint, watcherId, clock.instant().plusSeconds(10)).getEventsCount() > 0) {
                return true;
            }
            waitBriefly();
        }
        return false;
    }

    private static void waitBriefly() {
        java.util.concurrent.locks.LockSupport.parkNanos(Duration.ofMillis(250).toNanos());
        if (Thread.currentThread().isInterrupted()) {
            throw new IllegalStateException("E2B real smoke was interrupted");
        }
    }

    private static void killQuietly(GeneratedE2bControlPlaneClient control, E2bControlSession session, Clock clock) {
        if (session == null) {
            return;
        }
        try {
            control.kill(session.sandboxId(), clock.instant().plusSeconds(30));
        } catch (RuntimeException ignored) {
            // Best-effort cleanup must not hide the smoke failure that led here.
        }
    }

    private static String firstEnvironment(String primary, String fallback) {
        String value = System.getenv(primary);
        if (value == null || value.isBlank()) {
            value = System.getenv(fallback);
        }
        return value == null || value.isBlank() ? null : value;
    }
}
