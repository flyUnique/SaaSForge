package io.saasforge.sandbox.application;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.provider.SandboxProviderRequests;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxCreateProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileListRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileMkdirRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileMoveRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileReadRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileRemoveRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileStatRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileWatchRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileWriteRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxPortExposeRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxPortPolicy;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxPortResolveRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxPortRevokeRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessAttachRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessCloseInputRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessInspectRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessInputRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessKillRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessLimits;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessListRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessResizeRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessSignalRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessStartRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessWaitRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderInstanceReference;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderInstanceSelector;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderPortTarget;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderProcessReference;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderSnapshotReference;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxSnapshotCreateRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxSnapshotRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxSnapshotRestoreRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxUsageReadRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxWorkspacePath;
import io.saasforge.sandbox.provider.SandboxProviderResourceAttempt;
import io.saasforge.sandbox.provider.SandboxProviderResourceAttemptKind;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SandboxProviderRequestCodecTest {
    @Test
    void roundTripsAnEmptyFinalFileWrite() {
        String digest = "sha256:" + "a".repeat(64);
        var original = new SandboxFileWriteRequest(new SandboxProviderInstanceReference("instance"),
                new SandboxWorkspacePath("empty"), new byte[0], 0, digest, true, digest);
        var codec = new SandboxProviderRequestCodec(new tools.jackson.databind.json.JsonMapper());
        var replayed = (SandboxFileWriteRequest) codec.decode(SandboxOperationType.FILE_WRITE,
                codec.encode(SandboxOperationType.FILE_WRITE, original));
        assertThat(replayed.bytes()).isEmpty();
    }
    @org.junit.jupiter.api.Test
    void preservesExecutionPolicyAcrossPersistentRequestReplay() {
        var codec = new SandboxProviderRequestCodec(new tools.jackson.databind.json.JsonMapper());
        var original = new SandboxCreateProviderRequest(7001L, "sha256:" + "a".repeat(64),
                "sha256:" + "b".repeat(64), Duration.ofSeconds(10),
                new io.saasforge.sandbox.provider.SandboxExecutionPolicy(true, false));
        var replayed = (SandboxCreateProviderRequest) codec.decode(SandboxOperationType.SANDBOX_CREATE,
                codec.encode(SandboxOperationType.SANDBOX_CREATE, original));
        assertThat(replayed.executionPolicy()).isEqualTo(original.executionPolicy());
    }

    private static final String DIGEST_A = digest('a');
    private static final String DIGEST_B = digest('b');

    private final SandboxProviderRequestCodec codec = new SandboxProviderRequestCodec(new tools.jackson.databind.json.JsonMapper());

    @Test
    void roundTripsEveryOperationTypeWithDefaultObjectMapper() {
        for (SandboxOperationType type : SandboxOperationType.values()) {
            SandboxProviderRequest request = matchingRequest(type);

            String json = codec.encode(type, request);
            SandboxProviderRequest decoded = codec.decode(type, json);

            assertThat(decoded).isInstanceOf(request.getClass());
            assertThat(codec.encode(type, decoded)).isEqualTo(json);
        }
    }

    @Test
    void rejectsOperationTypeMismatchOnDecode() {
        String json = codec.encode(
                SandboxOperationType.SANDBOX_RENEW,
                matchingRequest(SandboxOperationType.SANDBOX_RENEW)
        );

        assertThatThrownBy(() -> codec.decode(SandboxOperationType.SANDBOX_KILL, json))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("operation type mismatch");
    }

    @Test
    void rejectsRemovedEnvironmentSecretsField() throws Exception {
        ObjectNode envelope = (ObjectNode) new tools.jackson.databind.json.JsonMapper().readTree(codec.encode(
                SandboxOperationType.PROCESS_START,
                matchingRequest(SandboxOperationType.PROCESS_START)
        ));
        ObjectNode request = (ObjectNode) envelope.get("request");
        request.putObject("environmentSecrets").put("TOKEN", "tenant-token");

        assertThatThrownBy(() -> codec.decode(SandboxOperationType.PROCESS_START, envelope.toString()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("environmentSecrets");
    }

    @Test
    void encodedRequestKeepsOnlyLiteralProcessEnvironment() {
        String json = codec.encode(
                SandboxOperationType.PROCESS_START,
                matchingRequest(SandboxOperationType.PROCESS_START)
        );

        assertThat(json).doesNotContain("environmentSecrets");
        assertThat(json).contains("environmentLiterals");
        assertThat(json).contains("[REDACTED]");
    }

    private static SandboxProviderRequest matchingRequest(SandboxOperationType type) {
        SandboxProviderInstanceReference instance = new SandboxProviderInstanceReference("provider-sandbox-1");
        SandboxProviderProcessReference process = new SandboxProviderProcessReference("provider-process-1");
        SandboxProviderSnapshotReference snapshot = new SandboxProviderSnapshotReference("provider-snapshot-1");
        SandboxWorkspacePath path = new SandboxWorkspacePath("workspace/file.txt");
        return switch (type) {
            case SANDBOX_CREATE -> new SandboxCreateProviderRequest(7001L, DIGEST_A, DIGEST_B, Duration.ofMinutes(30));
            case SANDBOX_INSPECT -> new SandboxProviderRequests.SandboxInspectProviderRequest(instance);
            case SANDBOX_CONNECT -> new SandboxProviderRequests.SandboxConnectProviderRequest(instance);
            case SANDBOX_RENEW -> new SandboxProviderRequests.SandboxRenewProviderRequest(
                    instance,
                    Instant.parse("2026-08-25T09:00:00Z")
            );
            case SANDBOX_PAUSE -> new SandboxProviderRequests.SandboxPauseProviderRequest(instance);
            case SANDBOX_RESUME -> new SandboxProviderRequests.SandboxResumeProviderRequest(instance, Optional.of(snapshot));
            case SANDBOX_KILL -> new SandboxProviderRequests.SandboxKillProviderRequest(instance);
            case SANDBOX_LIST -> new SandboxProviderRequests.SandboxProviderListRequest(List.of(
                    new SandboxProviderInstanceSelector(
                            7001L,
                            Optional.empty(),
                            "scope-tag-1",
                            Optional.of(new SandboxProviderResourceAttempt(
                                    SandboxProviderResourceAttemptKind.INITIAL_CREATE,
                                    9001L,
                                    SandboxOperationType.SANDBOX_CREATE,
                                    DIGEST_A
                            ))
                    )), 1);
            case PROCESS_START -> new SandboxProcessStartRequest(
                    instance,
                    8001L,
                    "python",
                    List.of("-V"),
                    new SandboxWorkspacePath("workspace"),
                    Map.of("MODE", "test"),
                    new SandboxProcessLimits(1, 256 * 1024 * 1024L, 1024 * 1024L, Duration.ofMinutes(1)),
                    false
            );
            case PROCESS_LIST -> new SandboxProcessListRequest(instance, 10);
            case PROCESS_INSPECT -> new SandboxProcessInspectRequest(instance, 8001L, process);
            case PROCESS_ATTACH -> new SandboxProcessAttachRequest(instance, 8001L, process);
            case PROCESS_INPUT -> new SandboxProcessInputRequest(
                    instance, 8001L, process, new byte[]{1}, 0, DIGEST_A, true, false);
            case PROCESS_CLOSE_INPUT -> new SandboxProcessCloseInputRequest(instance, 8001L, process);
            case PROCESS_SIGNAL -> new SandboxProcessSignalRequest(instance, 8001L, process, "TERM");
            case PROCESS_RESIZE -> new SandboxProcessResizeRequest(instance, 8001L, process, 80, 24);
            case PROCESS_WAIT -> new SandboxProcessWaitRequest(instance, 8001L, process, Duration.ofSeconds(5));
            case PROCESS_KILL -> new SandboxProcessKillRequest(instance, 8001L, process);
            case FILE_STAT -> new SandboxFileStatRequest(instance, path);
            case FILE_READ -> new SandboxFileReadRequest(instance, path, 0, 1024);
            case FILE_WRITE -> new SandboxFileWriteRequest(instance, path, new byte[]{1}, 0, DIGEST_A, true, DIGEST_B);
            case FILE_LIST -> new SandboxFileListRequest(instance, new SandboxWorkspacePath("workspace"), 10);
            case FILE_MKDIR -> new SandboxFileMkdirRequest(instance, new SandboxWorkspacePath("workspace/out"), true);
            case FILE_MOVE -> new SandboxFileMoveRequest(instance, path, new SandboxWorkspacePath("workspace/file2.txt"), true);
            case FILE_REMOVE -> new SandboxFileRemoveRequest(instance, path, false);
            case FILE_WATCH -> new SandboxFileWatchRequest(
                    instance,
                    new SandboxWorkspacePath("workspace"),
                    true,
                    SandboxProviderRequests.SandboxFileWatchAction.CREATE,
                    Optional.empty(),
                    0,
                    Duration.ZERO);
            case PORT_EXPOSE -> new SandboxPortExposeRequest(
                    new SandboxProviderPortTarget(instance, 8080, "http"),
                    new SandboxPortPolicy(true, Duration.ofMinutes(5), List.of("127.0.0.1/32"))
            );
            case PORT_RESOLVE -> new SandboxPortResolveRequest(new SandboxProviderRequests.SandboxPortLeaseReference("lease-1"));
            case PORT_REQUEST -> new io.saasforge.sandbox.provider.SandboxPortHttpRequest(
                    new SandboxProviderRequests.SandboxPortLeaseReference("lease-1"), "GET", "/", Map.of(), new byte[0], 1024);
            case PORT_REVOKE -> new SandboxPortRevokeRequest(new SandboxProviderRequests.SandboxPortLeaseReference("lease-1"));
            case SNAPSHOT_CREATE -> new SandboxSnapshotCreateRequest(instance, new SandboxSnapshotRequest(false, "manual"));
            case SNAPSHOT_RESTORE -> new SandboxSnapshotRestoreRequest(instance, snapshot, true);
            case USAGE_READ -> new SandboxUsageReadRequest(instance);
        };
    }

    private static String digest(char character) {
        return "sha256:" + String.valueOf(character).repeat(64);
    }
}
