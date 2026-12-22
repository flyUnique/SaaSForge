package io.saasforge.sandbox.application.execution;

import io.saasforge.sandbox.application.CreateSandboxCommand;
import io.saasforge.sandbox.application.InspectSandboxCommand;
import io.saasforge.sandbox.application.PauseSandboxCommand;
import io.saasforge.sandbox.application.QuerySandboxOperationResultCommand;
import io.saasforge.sandbox.application.ReconcileSandboxOperationCommand;
import io.saasforge.sandbox.application.RenewSandboxCommand;
import io.saasforge.sandbox.application.RequestSandboxTerminateCommand;
import io.saasforge.sandbox.application.ResumeSandboxCommand;
import io.saasforge.sandbox.application.SandboxGateway;
import io.saasforge.sandbox.application.SandboxInstanceView;
import io.saasforge.sandbox.application.SandboxOperationCommand;
import io.saasforge.sandbox.application.SandboxOperationResultView;
import io.saasforge.sandbox.application.SandboxOperationView;
import io.saasforge.sandbox.application.SandboxProcessView;
import io.saasforge.sandbox.application.StartSandboxProcessCommand;
import io.saasforge.sandbox.config.SandboxRuntimeProperties;
import io.saasforge.sandbox.core.runtime.SandboxError;
import io.saasforge.sandbox.core.runtime.SandboxErrorCategory;
import io.saasforge.sandbox.core.runtime.SandboxInstance;
import io.saasforge.sandbox.core.runtime.SandboxInstanceStatus;
import io.saasforge.sandbox.core.runtime.SandboxOperation;
import io.saasforge.sandbox.core.runtime.SandboxOperationOrigin;
import io.saasforge.sandbox.core.runtime.SandboxOperationStatus;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.runtime.SandboxProcess;
import io.saasforge.sandbox.core.runtime.SandboxProcessStatus;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxArtifactInputRequest;
import io.saasforge.sandbox.port.SandboxArtifactOutputRequest;
import io.saasforge.sandbox.port.SandboxArtifactPort;
import io.saasforge.sandbox.port.SandboxArtifactReference;
import io.saasforge.sandbox.port.SandboxArtifactSource;
import io.saasforge.sandbox.port.SandboxArtifactStagingRequest;
import io.saasforge.sandbox.port.SandboxEventRepository;
import io.saasforge.sandbox.port.SandboxInlineInputWitness;
import io.saasforge.sandbox.port.SandboxInlineInputWrite;
import io.saasforge.sandbox.port.SandboxInstanceRepository;
import io.saasforge.sandbox.port.SandboxOperationRepository;
import io.saasforge.sandbox.port.SandboxProcessRepository;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileReadRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileStatRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileWriteRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessLimits;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessWaitRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderInstanceReference;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderProcessReference;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxWorkspacePath;

import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DefaultSandboxExecutionFacadeTest {

    private static final SandboxRuntimeScope SCOPE = new SandboxRuntimeScope(10L, 2L);
    private static final Instant NOW = Instant.parse("2026-08-25T10:00:00Z");
    private static final String DIGEST = "sha256:" + "a".repeat(64);

    private final InMemoryInstanceRepository instances = new InMemoryInstanceRepository();
    private final InMemoryOperationRepository operations = new InMemoryOperationRepository();
    private final InMemoryProcessRepository processes = new InMemoryProcessRepository();
    private final RecordingArtifactPort artifactPort = new RecordingArtifactPort();
    private final RecordingSandboxGateway gateway = new RecordingSandboxGateway(instances, operations, processes);
    private final DefaultSandboxExecutionFacade facade = new DefaultSandboxExecutionFacade(
            gateway,
            instances,
            operations,
            processes,
            artifactPort,
            new ConfiguredSandboxSystemActorPolicy(properties()),
            properties(),
            Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void preservesExplicitResourceScopesThroughGatewayCreation() {
        var scopes = new io.saasforge.sandbox.core.scope.SandboxResourceScopes(
                io.saasforge.metadata.MetadataScope.GLOBAL,
                io.saasforge.metadata.MetadataScope.APP,
                io.saasforge.metadata.MetadataScope.GLOBAL);
        var result = facade.executeAndWait(new ExecuteSandboxProcessCommand(
                new SandboxExecutionAuthority.System(SCOPE, "FILE_PARSE_STAGE", null, "sandbox-system:FILE_PARSE_STAGE"),
                "FILE_PARSE_STAGE", "request-1", "file-parse-python", 2, "file-parse-small", 3,
                "file-parse-cloud-function", 4, processSpec(), List.of(), Set.of(), Duration.ofSeconds(30), "scoped", scopes));
        assertThat(result.status()).isEqualTo(SandboxExecutionResult.Status.SUCCEEDED);
        assertThat(gateway.createCommands).singleElement().satisfies(command -> assertThat(command.resourceScopes()).isEqualTo(scopes));
    }

    @Test
    void continuesWaitingAfterProviderPollReturnsRunning() {
        gateway.runningWaitPolls = 2;
        var result = facade.executeAndWait(new ExecuteSandboxProcessCommand(
                new SandboxExecutionAuthority.System(SCOPE, "FILE_PARSE_STAGE", null, "sandbox-system:FILE_PARSE_STAGE"),
                "FILE_PARSE_STAGE", "request-1", "file-parse-python", 2, "file-parse-small", 3,
                "file-parse-cloud-function", 4, processSpec(), List.of(), Set.of(), Duration.ofSeconds(30), "polling"));
        assertThat(result.status()).isEqualTo(SandboxExecutionResult.Status.SUCCEEDED);
        assertThat(gateway.calls.stream().filter(call -> call.equals("operate:PROCESS_WAIT")).count()).isEqualTo(3);
        assertThat(gateway.waitTimeouts).containsOnly(Duration.ofSeconds(20));
    }

    @Test
    void preservesUnknownStorageDispatchWithoutStartingSandboxProcess() {
        var viewer = mock(SecurityContext.class);
        when(viewer.tenantId()).thenReturn(SCOPE.tenantId());
        when(viewer.appId()).thenReturn(SCOPE.sourceAppId());
        when(viewer.actor()).thenReturn(new SecurityActor(PrincipalType.SYS_USER, 501L, "Test viewer", "ADMIN"));
        byte[] bytes = "inline".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        artifactPort.stagingFailure = new io.saasforge.file.application.FileStorageWriteUnknownException();
        var command = new ExecuteSandboxProcessCommand(new SandboxExecutionAuthority.User(viewer), "USER_INPUT", "request-1",
                "file-parse-python", 2, "file-parse-small", 3, "file-parse-cloud-function", 4, processSpec(),
                List.of(new SandboxInlineInputArtifact(new SandboxWorkspacePath("input.txt"), bytes, digest(bytes),
                        "input.txt", "text/plain", "REQUEST")), Set.of(), Duration.ofSeconds(5), "unknown-input");

        var result = facade.executeAndWait(command);

        assertThat(result.status()).isEqualTo(SandboxExecutionResult.Status.UNKNOWN);
        assertThat(result.sideEffectMayHaveOccurred()).isTrue();
        assertThat(result.processId()).isNull();
        assertThat(gateway.calls).containsExactly("create", "terminate");
    }

    @Test
    void archivesLargeAndEmptyOutputsWithVerifiedBytes() {
        for (int size : new int[]{0, 2 * 1024 * 1024}) {
            gateway.outputBytes = new byte[size];
            var result = facade.executeAndWait(new ExecuteSandboxProcessCommand(
                    new SandboxExecutionAuthority.System(SCOPE, "FILE_PARSE_STAGE", null, "sandbox-system:FILE_PARSE_STAGE"),
                    "FILE_PARSE_STAGE", "request-1", "file-parse-python", 2, "file-parse-small", 3,
                    "file-parse-cloud-function", 4, processSpec(), List.of(), Set.of("output.bin"),
                    Duration.ofSeconds(5), "output-" + size));
            assertThat(result.status()).isEqualTo(SandboxExecutionResult.Status.SUCCEEDED);
            assertThat(result.artifacts()).singleElement().satisfies(artifact -> {
                assertThat(artifact.sizeBytes()).isEqualTo(size);
                assertThat(artifact.digest()).isEqualTo(digest(gateway.outputBytes));
            });
        }
    }

    @Test
    void archivesAuthenticatedOutputWithTheAcceptedStatAndOrderedReadOperations() {
        var viewer = mock(SecurityContext.class);
        when(viewer.tenantId()).thenReturn(SCOPE.tenantId());
        when(viewer.appId()).thenReturn(SCOPE.sourceAppId());
        when(viewer.actor()).thenReturn(new SecurityActor(PrincipalType.SYS_USER, 501L, "Test viewer", "ADMIN"));
        gateway.outputBytes = new byte[600 * 1024];
        var result = facade.executeAndWait(new ExecuteSandboxProcessCommand(
                new SandboxExecutionAuthority.User(viewer), "USER_OUTPUT", "request-1", "file-parse-python", 2,
                "file-parse-small", 3, "file-parse-cloud-function", 4, processSpec(), List.of(), Set.of("output.bin"),
                Duration.ofSeconds(5), "owned-output"));
        assertThat(result.status()).isEqualTo(SandboxExecutionResult.Status.SUCCEEDED);
        assertThat(artifactPort.outputRequests).singleElement().satisfies(output -> {
            var witness = output.archiveWitness();
            assertThat(witness.viewer()).isSameAs(viewer);
            assertThat(witness.deadline()).isEqualTo(NOW.plusSeconds(5));
            var originalStat = operations.findByIdempotencyKey(SCOPE, output.sandboxId(),
                    "owned-output:output-read:output.bin:file-stat:output.bin").orElseThrow();
            assertThat(witness.statOperationId()).isEqualTo(originalStat.id());
            var originalFirstRead = operations.findByIdempotencyKey(SCOPE, output.sandboxId(),
                    "owned-output:output-read:output.bin:file-read:output.bin:0").orElseThrow();
            assertThat(witness.readOperationIds()).containsExactly(originalFirstRead.id(), output.operationId());
        });
    }

    @Test
    void originalCommandRecoversConfirmedOutputAfterItsFailedExecutionTerminates() {
        var viewer = mock(SecurityContext.class);
        when(viewer.tenantId()).thenReturn(SCOPE.tenantId());
        when(viewer.appId()).thenReturn(SCOPE.sourceAppId());
        when(viewer.actor()).thenReturn(new SecurityActor(PrincipalType.SYS_USER, 501L, "Test viewer", "ADMIN"));
        artifactPort.failArchiveOnce = true;
        artifactPort.recoverArchives = true;
        var command = new ExecuteSandboxProcessCommand(new SandboxExecutionAuthority.User(viewer), "USER_OUTPUT", "request-1",
                "file-parse-python", 2, "file-parse-small", 3, "file-parse-cloud-function", 4, processSpec(),
                List.of(), Set.of("workspace/result.json"), Duration.ofSeconds(5), "confirmed-output");

        assertThatThrownBy(() -> facade.executeAndWait(command)).hasMessage("fixture workspace publication failed");
        var original = instances.findById(SCOPE, 101L).orElseThrow();
        assertThat(original.status()).isEqualTo(SandboxInstanceStatus.TERMINATED);
        assertThat(operations.findByIdempotencyKey(SCOPE, original.id(), "confirmed-output:sandbox-terminate"))
                .hasValueSatisfying(operation -> assertThat(operation.status()).isEqualTo(SandboxOperationStatus.SUCCEEDED));
        int operationCount = operations.rows.size();

        var recovered = facade.executeAndWait(command);
        assertThat(recovered.status()).isEqualTo(SandboxExecutionResult.Status.SUCCEEDED);
        assertThat(recovered.artifacts()).singleElement().satisfies(output ->
                assertThat(output.fileCode()).isEqualTo("archived-workspace-result-json"));
        assertThat(operations.rows).hasSize(operationCount);
        assertThat(gateway.calls.stream().filter("terminate"::equals)).hasSize(1);
        assertThat(artifactPort.recoveredTerminationIds).singleElement().isEqualTo(
                operations.findByIdempotencyKey(SCOPE, original.id(), "confirmed-output:sandbox-terminate").orElseThrow().id());
        assertThat(recovered.safeOutput()).containsKey("outputs");
        var changed = new ExecuteSandboxProcessCommand(command.authority(), command.ownerType(), command.ownerRef(),
                command.templateCode(), command.templateVersion(), command.profileCode(), command.profileVersion(),
                command.providerRouteCode(), command.providerRouteVersion(), command.process(), List.of(),
                Set.of("other.json"), command.waitTimeout(), command.idempotencyKey());
        assertThatThrownBy(() -> facade.executeAndWait(changed)).hasMessage("fixture creation digest conflict");
        assertThat(operations.rows).hasSize(operationCount);
    }

    @Test
    void managedInputCommitsOriginalBytesAndSessionBeforeStaging() {
        var viewer = mock(SecurityContext.class);
        when(viewer.tenantId()).thenReturn(SCOPE.tenantId());
        when(viewer.appId()).thenReturn(SCOPE.sourceAppId());
        when(viewer.actor()).thenReturn(new SecurityActor(PrincipalType.SYS_USER, 501L, "Test viewer", "ADMIN"));
        when(viewer.authMethod()).thenReturn(AuthenticationMethod.BEARER);
        when(viewer.sessionId()).thenReturn(5011L);
        artifactPort.managedInputs = true;
        byte[] bytes = "original inline".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        var path = new SandboxWorkspacePath("input.txt");
        var command = new ExecuteSandboxProcessCommand(new SandboxExecutionAuthority.User(viewer), "USER_INPUT", "request-1",
                "file-parse-python", 2, "file-parse-small", 3, "file-parse-cloud-function", 4, processSpec(),
                List.of(new SandboxInlineInputArtifact(path, bytes, digest(bytes), "input.txt", "text/plain", "REQUEST")),
                Set.of(), Duration.ofSeconds(5), "managed-input");

        assertThat(facade.executeAndWait(command).status()).isEqualTo(SandboxExecutionResult.Status.SUCCEEDED);
        var witness = artifactPort.stagingRequests.getFirst().witness();
        assertThat(witness.creation()).isEqualTo(gateway.createCommands.getFirst());
        assertThat(witness.creation().inlineInputDigest()).isNotNull();
        assertThat(witness.inputs()).singleElement().satisfies(input -> {
            assertThat(input.path()).isEqualTo(path);
            assertThat(input.size()).isEqualTo(bytes.length);
            assertThat(input.digest()).isEqualTo(digest(bytes));
        });
        assertThat(artifactPort.inputRequests).singleElement().satisfies(read -> assertThat(read.witness()).isSameAs(witness));

        when(viewer.sessionId()).thenReturn(5012L);
        assertThatThrownBy(() -> facade.executeAndWait(command)).hasMessage("fixture creation digest conflict");
        assertThat(artifactPort.stagingRequests).hasSize(1);
        assertThat(gateway.fileWrites).hasSize(1);
    }

    @Test
    void managedInputRefusesWriteAfterFenceChangesDuringReadback() {
        var command = managedInputCommand("changed-input-fence");
        artifactPort.afterInputRead = () -> {
            var instance = instances.findById(SCOPE, 101L).orElseThrow();
            instance.transitionTo(SandboxInstanceStatus.PAUSING, NOW, instance.fencingToken());
            instance.transitionTo(SandboxInstanceStatus.PAUSED, NOW, instance.fencingToken());
            instance.transitionTo(SandboxInstanceStatus.RESUMING, NOW, instance.fencingToken());
            instance.transitionTo(SandboxInstanceStatus.RUNNING, NOW, instance.fencingToken());
        };

        assertThatThrownBy(() -> facade.executeAndWait(command)).hasMessageContaining("inline input fence");
        assertThat(gateway.fileWrites).isEmpty();
    }

    @Test
    void concurrentExactInputReplayDoesNotStageOrTerminateTheOwnersSandbox() throws Exception {
        var command = managedInputCommand("concurrent-input");
        var putStarted = new CountDownLatch(1);
        var releasePut = new CountDownLatch(1);
        artifactPort.beforeStage = () -> {
            putStarted.countDown();
            try {
                if (!releasePut.await(10, TimeUnit.SECONDS)) throw new AssertionError("PUT was not released");
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new AssertionError(interrupted);
            }
        };
        try (var executor = Executors.newSingleThreadExecutor()) {
            var owner = executor.submit(() -> facade.executeAndWait(command));
            try {
                assertThat(putStarted.await(5, TimeUnit.SECONDS)).isTrue();
                // The durable File operation is already in progress when an exact retry reaches staging.
                artifactPort.stagingFailure = new IllegalStateException("fixture original PUT is already in progress");
                var observer = facade.executeAndWait(command);
                assertThat(observer.status()).isEqualTo(SandboxExecutionResult.Status.UNKNOWN);
                assertThat(gateway.calls).doesNotContain("terminate");
            } finally {
                releasePut.countDown();
            }
            assertThat(owner.get(5, TimeUnit.SECONDS).status()).isEqualTo(SandboxExecutionResult.Status.SUCCEEDED);
        }
        assertThat(artifactPort.stagingRequests).hasSize(1);
        assertThat(gateway.fileWrites).hasSize(1);
        assertThat(gateway.calls.stream().filter("terminate"::equals)).hasSize(1);
    }

    @Test
    void interruptedBeforeStagingReplayUsesTheOriginalDeadline() {
        var command = managedInputCommand("interrupted-before-staging");
        var binding = new io.saasforge.sandbox.application.SandboxActorRef("SYS_USER", 501L, null);
        var input = command.inlineInputArtifacts().getFirst();
        var manifest = List.of(new SandboxInlineInputWitness.Input(input.targetPath(), input.safeFilename(), input.contentType(),
                input.bytes().length, input.digest(), input.classification()));
        gateway.createForInlineExecution(new CreateSandboxCommand(SCOPE, binding, command.ownerType(), command.ownerRef(),
                command.templateCode(), command.templateVersion(), command.profileCode(), command.profileVersion(),
                command.providerRouteCode(), command.providerRouteVersion(), "interrupted-before-staging:sandbox-create",
                command.resourceScopes(), null, SandboxInlineInputWitness.digest(5011L, manifest, command.waitTimeout())));

        var clock = Clock.fixed(NOW.plus(command.waitTimeout()).plusSeconds(1), ZoneOffset.UTC);
        var observer = new DefaultSandboxExecutionFacade(gateway, instances, operations, processes, artifactPort,
                new ConfiguredSandboxSystemActorPolicy(properties()), properties(), clock);

        assertThat(observer.executeAndWait(command).status()).isEqualTo(SandboxExecutionResult.Status.TIMED_OUT);
        assertThat(artifactPort.stagingRequests).isEmpty();
        assertThat(gateway.fileWrites).isEmpty();
        assertThat(gateway.calls).doesNotContain("terminate");
    }

    private ExecuteSandboxProcessCommand managedInputCommand(String key) {
        var viewer = mock(SecurityContext.class);
        when(viewer.tenantId()).thenReturn(SCOPE.tenantId());
        when(viewer.appId()).thenReturn(SCOPE.sourceAppId());
        when(viewer.actor()).thenReturn(new SecurityActor(PrincipalType.SYS_USER, 501L, "Test viewer", "ADMIN"));
        when(viewer.authMethod()).thenReturn(AuthenticationMethod.BEARER);
        when(viewer.sessionId()).thenReturn(5011L);
        artifactPort.managedInputs = true;
        byte[] bytes = "original inline".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        var path = new SandboxWorkspacePath("input.txt");
        return new ExecuteSandboxProcessCommand(new SandboxExecutionAuthority.User(viewer), "USER_INPUT", "request-1",
                "file-parse-python", 2, "file-parse-small", 3, "file-parse-cloud-function", 4, processSpec(),
                List.of(new SandboxInlineInputArtifact(path, bytes, digest(bytes), "input.txt", "text/plain", "REQUEST")),
                Set.of(), Duration.ofSeconds(5), key);
    }

    @Test
    void enablingManagedInputsPreservesAnOlderConfirmedOutputRecovery() {
        var viewer = mock(SecurityContext.class);
        when(viewer.tenantId()).thenReturn(SCOPE.tenantId());
        when(viewer.appId()).thenReturn(SCOPE.sourceAppId());
        when(viewer.actor()).thenReturn(new SecurityActor(PrincipalType.SYS_USER, 501L, "Test viewer", "ADMIN"));
        when(viewer.authMethod()).thenReturn(AuthenticationMethod.BEARER);
        when(viewer.sessionId()).thenReturn(5011L);
        artifactPort.failArchiveOnce = true;
        artifactPort.recoverArchives = true;
        byte[] bytes = "older input".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        var command = new ExecuteSandboxProcessCommand(new SandboxExecutionAuthority.User(viewer), "USER_INPUT", "request-1",
                "file-parse-python", 2, "file-parse-small", 3, "file-parse-cloud-function", 4, processSpec(),
                List.of(new SandboxInlineInputArtifact(new SandboxWorkspacePath("input.txt"), bytes, digest(bytes),
                        "input.txt", "text/plain", "REQUEST")), Set.of("result.txt"), Duration.ofSeconds(5), "historic-input");
        assertThatThrownBy(() -> facade.executeAndWait(command)).hasMessage("fixture workspace publication failed");
        var original = gateway.createCommands.getFirst();
        assertThat(original.archiveExecutionDigest()).isNotNull();
        assertThat(original.inlineInputDigest()).isNull();

        artifactPort.managedInputs = true;
        var recovered = facade.executeAndWait(command);

        assertThat(recovered.status()).isEqualTo(SandboxExecutionResult.Status.SUCCEEDED);
        assertThat(gateway.createCommands).containsExactly(original);
        assertThat(artifactPort.stagingRequests).singleElement().satisfies(request -> assertThat(request.witness()).isNull());
    }

    @Test
    void exactPendingTerminationReturnsTypedTimeoutAndCanLaterRecover() {
        var viewer = mock(SecurityContext.class);
        when(viewer.tenantId()).thenReturn(SCOPE.tenantId());
        when(viewer.appId()).thenReturn(SCOPE.sourceAppId());
        when(viewer.actor()).thenReturn(new SecurityActor(PrincipalType.SYS_USER, 501L, "Test viewer", "ADMIN"));
        var now = new AtomicReference<>(NOW);
        var clock = mock(Clock.class);
        when(clock.instant()).thenAnswer(invocation -> now.get());
        artifactPort.failArchiveOnce = true;
        artifactPort.recoverArchives = true;
        gateway.afterPendingTermination = () -> now.set(NOW.plusSeconds(6));
        var runtime = new DefaultSandboxExecutionFacade(gateway, instances, operations, processes, artifactPort,
                new ConfiguredSandboxSystemActorPolicy(properties()), properties(), clock);
        var command = new ExecuteSandboxProcessCommand(new SandboxExecutionAuthority.User(viewer), "USER_OUTPUT", "request-1",
                "file-parse-python", 2, "file-parse-small", 3, "file-parse-cloud-function", 4, processSpec(),
                List.of(), Set.of("workspace/result.json"), Duration.ofSeconds(5), "pending-archive");

        assertThatThrownBy(() -> runtime.executeAndWait(command)).hasMessage("fixture workspace publication failed");
        var original = instances.findById(SCOPE, 101L).orElseThrow();
        assertThat(original.status()).isEqualTo(SandboxInstanceStatus.TERMINATING);
        var termination = operations.findByIdempotencyKey(SCOPE, original.id(), "pending-archive:sandbox-terminate").orElseThrow();
        assertThat(termination.status()).isEqualTo(SandboxOperationStatus.PENDING);
        int operationCount = operations.rows.size();

        operations.afterRead = () -> now.set(NOW.plusSeconds(12));
        var pending = runtime.executeAndWait(command);
        assertThat(pending.status()).isEqualTo(SandboxExecutionResult.Status.TIMED_OUT);
        assertThat(pending.operationId()).isEqualTo(termination.id());
        assertThat(pending.sideEffectMayHaveOccurred()).isTrue();
        assertThat(operations.rows).hasSize(operationCount);
        assertThat(artifactPort.recoveredTerminationIds).isEmpty();

        operations.afterRead = null;
        termination.markInFlight(now.get(), termination.fencingToken());
        termination.complete(now.get(), termination.fencingToken());
        original.transitionTo(SandboxInstanceStatus.TERMINATED, now.get(), original.fencingToken());
        assertThat(runtime.executeAndWait(command).status()).isEqualTo(SandboxExecutionResult.Status.SUCCEEDED);
        assertThat(gateway.calls.stream().filter("terminate"::equals)).hasSize(1);
        assertThat(operations.rows).hasSize(operationCount);
    }

    @Test
    void rejectsCorruptInputBeforeWritingOrStartingProcess() {
        artifactPort.corruptRead = true;
        byte[] bytes = new byte[]{1, 2, 3};
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> facade.executeAndWait(new ExecuteSandboxProcessCommand(
                new SandboxExecutionAuthority.System(SCOPE, "FILE_PARSE_STAGE", null, "sandbox-system:FILE_PARSE_STAGE"),
                "FILE_PARSE_STAGE", "request-1", "file-parse-python", 2, "file-parse-small", 3,
                "file-parse-cloud-function", 4, processSpec(),
                List.of(new SandboxInlineInputArtifact(new SandboxWorkspacePath("input"), bytes, digest(bytes),
                        "input", "application/octet-stream", "REQUEST")), Set.of(), Duration.ofSeconds(5), "corrupt")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("digest mismatch");
        assertThat(gateway.calls).containsExactly("create", "terminate");
    }

    @Test
    void executesLargeAndEmptyInputUsingBoundedTransfers() {
        for (int size : new int[]{0, 2 * 1024 * 1024}) {
            byte[] bytes = new byte[size];
            var result = facade.executeAndWait(new ExecuteSandboxProcessCommand(
                    new SandboxExecutionAuthority.System(SCOPE, "FILE_PARSE_STAGE", null, "sandbox-system:FILE_PARSE_STAGE"),
                    "FILE_PARSE_STAGE", "request-1", "file-parse-python", 2, "file-parse-small", 3,
                    "file-parse-cloud-function", 4, processSpec(),
                    List.of(new SandboxInlineInputArtifact(new SandboxWorkspacePath("input.bin"), bytes,
                            digest(bytes), "input.bin", "application/octet-stream", "FILE_PARSE_STAGE_REQUEST")),
                    Set.of(), Duration.ofSeconds(5), "input-" + size));
            assertThat(result.status()).isEqualTo(SandboxExecutionResult.Status.SUCCEEDED);
        }
        assertThat(gateway.fileWrites).allSatisfy(write -> assertThat(write.bytes().length).isLessThan(768 * 1024));
        assertThat(gateway.fileWrites.stream().mapToInt(write -> write.bytes().length).sum()).isEqualTo(2 * 1024 * 1024);
    }

    @Test
    void executesProcessWithInlineInputThenArchivesExactOutputAndTerminates() {
        byte[] requestBytes = "{\"stage\":\"EXTRACT\"}".getBytes(java.nio.charset.StandardCharsets.UTF_8);

        SandboxExecutionResult result = facade.executeAndWait(new ExecuteSandboxProcessCommand(
                new SandboxExecutionAuthority.System(SCOPE, "FILE_PARSE_STAGE", null, "sandbox-system:FILE_PARSE_STAGE"),
                "FILE_PARSE_STAGE",
                "request-1",
                "file-parse-python",
                2,
                "file-parse-small",
                3,
                "file-parse-cloud-function",
                4,
                processSpec(),
                List.of(new SandboxInlineInputArtifact(
                        new SandboxWorkspacePath("workspace/request.json"),
                        requestBytes,
                        digest(requestBytes),
                        "request.json",
                        "application/json",
                        "FILE_PARSE_STAGE_REQUEST")),
                Set.of("workspace/result.json"),
                Duration.ofSeconds(5),
                "caller-key"));

        assertThat(result.status()).isEqualTo(SandboxExecutionResult.Status.SUCCEEDED);
        assertThat(gateway.calls).containsExactly(
                "create",
                "operate:FILE_WRITE",
                "start",
                "operate:PROCESS_WAIT",
                "operate:FILE_STAT",
                "operate:FILE_READ",
                "terminate");
        assertThat(operations.terminateWaitKeys)
                .containsExactly("caller-key:sandbox-terminate");
        assertThat(gateway.createCommands).singleElement().satisfies(command -> {
            assertThat(command.ownerType()).isEqualTo("FILE_PARSE_STAGE");
            assertThat(command.ownerRef()).isEqualTo("request-1");
            assertThat(command.providerRouteCode()).isEqualTo("file-parse-cloud-function");
        });
        assertThat(artifactPort.stagingRequests).singleElement().satisfies(request -> {
            assertThat(request.sandboxId()).isEqualTo(101L);
            assertThat(request.workspacePath().value()).isEqualTo("workspace/request.json");
            assertThat(request.filename()).isEqualTo("request.json");
            assertThat(request.role()).isEqualTo("INPUT");
        });
        assertThat(gateway.fileWrites).singleElement().satisfies(write -> {
            assertThat(write.path().value()).isEqualTo("workspace/request.json");
            assertThat(new String(write.bytes(), java.nio.charset.StandardCharsets.UTF_8))
                    .isEqualTo("{\"stage\":\"EXTRACT\"}");
        });
        assertThat(artifactPort.outputRequests).singleElement().satisfies(output -> {
            assertThat(output.workspacePath().value()).isEqualTo("workspace/result.json");
            assertThat(output.role()).isEqualTo("OUTPUT");
            assertThat(output.digest()).isEqualTo(digest("result-bytes".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            assertThat(output.filename()).isEqualTo("result.json");
        });
        assertThat(result.safeOutput()).containsEntry("outputs", Map.of("workspace/result.json", "result-bytes"));
        assertThat(result.artifacts()).singleElement()
                .extracting(SandboxArtifactReference::fileCode)
                .isEqualTo("archived-workspace-result-json");
    }

    @Test
    void unknownWaitReturnsPersistentReferenceAndStillRequestsTerminate() {
        gateway.waitStatus = SandboxOperationStatus.UNKNOWN;

        SandboxExecutionResult result = facade.executeAndWait(new ExecuteSandboxProcessCommand(
                new SandboxExecutionAuthority.System(SCOPE, "FILE_PARSE_STAGE", null, "sandbox-system:FILE_PARSE_STAGE"),
                "FILE_PARSE_STAGE",
                "request-1",
                "file-parse-python",
                2,
                "file-parse-small",
                3,
                "file-parse-cloud-function",
                4,
                processSpec(),
                List.of(),
                Set.of(),
                Duration.ofSeconds(5),
                "caller-key"));

        assertThat(result.status()).isEqualTo(SandboxExecutionResult.Status.UNKNOWN);
        assertThat(result.operationId()).isEqualTo(203L);
        assertThat(result.sideEffectMayHaveOccurred()).isTrue();
        assertThat(result.error()).isNotNull();
        assertThat(gateway.calls).containsExactly("create", "start", "operate:PROCESS_WAIT", "terminate");
        assertThat(operations.terminateWaitKeys)
                .containsExactly("caller-key:sandbox-terminate");
    }

    @Test
    void nativeExecutionKeepsItsOriginalDeadlineAcrossProviderWaitPolls() {
        gateway.runningWaitPolls=1;
        var command=new ExecuteSandboxProcessCommand(new SandboxExecutionAuthority.System(SCOPE,"FILE_PARSE_STAGE",null,"sandbox-system:FILE_PARSE_STAGE"),
                "FILE_PARSE_STAGE","request-1","file-parse-python",2,"file-parse-small",3,"file-parse-cloud-function",4,processSpec(),
                List.of(),Set.of(),Duration.ofSeconds(30),"native-window");
        var result=facade.executeAndWait(command,new SandboxExecutionLimits(NOW.plusSeconds(2),1024,128,128));
        assertThat(result.status()).isEqualTo(SandboxExecutionResult.Status.SUCCEEDED);
        assertThat(gateway.waitTimeouts).isNotEmpty().allSatisfy(timeout -> assertThat(timeout).isLessThanOrEqualTo(Duration.ofSeconds(2)));
    }

    @Test
    void nativeInputBudgetIsCheckedBeforeCreatingAnySandbox() {
        byte[] bytes=new byte[32];
        var command=new ExecuteSandboxProcessCommand(new SandboxExecutionAuthority.System(SCOPE,"FILE_PARSE_STAGE",null,"sandbox-system:FILE_PARSE_STAGE"),
                "FILE_PARSE_STAGE","request-1","file-parse-python",2,"file-parse-small",3,"file-parse-cloud-function",4,processSpec(),
                List.of(new SandboxInlineInputArtifact(new SandboxWorkspacePath("input"),bytes,digest(bytes),"input","application/json","REQUEST")),
                Set.of(),Duration.ofSeconds(30),"native-input-budget");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> facade.executeAndWait(command,new SandboxExecutionLimits(NOW.plusSeconds(10),16,128,128)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("input");
        assertThat(gateway.calls).isEmpty();
    }

    @Test
    void nativeOutputBudgetIsEnforcedByTheActualFileTransferBeforeReadingOrArchiving() {
        gateway.outputBytes=new byte[128];
        var command=new ExecuteSandboxProcessCommand(new SandboxExecutionAuthority.System(SCOPE,"FILE_PARSE_STAGE",null,"sandbox-system:FILE_PARSE_STAGE"),
                "FILE_PARSE_STAGE","request-1","file-parse-python",2,"file-parse-small",3,"file-parse-cloud-function",4,processSpec(),
                List.of(),Set.of("result.json"),Duration.ofSeconds(30),"native-output-budget");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> facade.executeAndWait(command,new SandboxExecutionLimits(NOW.plusSeconds(10),1024,8,8)))
                .isInstanceOfSatisfying(io.saasforge.sandbox.core.runtime.SandboxException.class,
                        failure -> assertThat(failure.error().code()).isEqualTo("SANDBOX_FILE_TOO_LARGE"));
        assertThat(gateway.reads).isEmpty();
    }

    @Test
    void anExpiredNativeWindowStartsNoSandboxOrProcess() {
        var command=new ExecuteSandboxProcessCommand(new SandboxExecutionAuthority.System(SCOPE,"FILE_PARSE_STAGE",null,"sandbox-system:FILE_PARSE_STAGE"),
                "FILE_PARSE_STAGE","request-1","file-parse-python",2,"file-parse-small",3,"file-parse-cloud-function",4,processSpec(),
                List.of(),Set.of(),Duration.ofSeconds(30),"native-expired");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> facade.executeAndWait(command,new SandboxExecutionLimits(NOW,1024,128,128)))
                .isInstanceOfSatisfying(io.saasforge.sandbox.core.runtime.SandboxException.class,
                        failure -> assertThat(failure.error().code()).isEqualTo("SANDBOX_NATIVE_DEADLINE_EXCEEDED"));
        assertThat(gateway.calls).isEmpty();
    }

    @Test
    void nativeCaptureKeepsRealReadReceiptsWithoutCreatingAnyInputOrOutputFileArchive() {
        byte[] input="{\"native\":true}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        gateway.outputBytes="{\"actual\":\"native return\"}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        var command=new ExecuteSandboxProcessCommand(new SandboxExecutionAuthority.System(SCOPE,"FILE_PARSE_STAGE",null,"sandbox-system:FILE_PARSE_STAGE"),
                "FILE_PARSE_STAGE","request-1","file-parse-python",2,"file-parse-small",3,"file-parse-cloud-function",4,processSpec(),
                List.of(new SandboxInlineInputArtifact(new SandboxWorkspacePath("request.json"),input,digest(input),"request.json","application/json","REQUEST")),
                Set.of("result.json"),Duration.ofSeconds(30),"native-capture");
        var selection = new io.saasforge.sandbox.application.SandboxMetadataSelection(DIGEST, DIGEST, DIGEST);
        SandboxNativeExecutionResult result=facade.captureAndWait(command,new SandboxExecutionLimits(NOW.plusSeconds(10),1024,1024,128,selection));
        assertThat(facade.supportsNativeSelection()).isTrue();
        assertThat(gateway.selections).containsExactly(selection);
        assertThat(facade.supportsNativeCapture()).isTrue();
        assertThat(result.execution().status()).isEqualTo(SandboxExecutionResult.Status.SUCCEEDED);
        assertThat(result.execution().artifacts()).isEmpty();
        assertThat(result.outputs()).singleElement().satisfies(output -> {
            assertThat(output.path().value()).isEqualTo("result.json");assertThat(output.bytes()).isEqualTo(gateway.outputBytes);
            assertThat(output.digest()).isEqualTo(digest(gateway.outputBytes));assertThat(output.statOperationId()).isPositive();
            assertThat(output.readOperationIds()).isNotEmpty().allSatisfy(id -> assertThat(gateway.reads).containsKey(id));
        });
        assertThat(artifactPort.stagingRequests).isEmpty();assertThat(artifactPort.outputRequests).isEmpty();
        assertThat(gateway.fileWrites).isNotEmpty();
    }

    @Test
    void emptyNativeCapturedOutputHasItsActualStatReceiptAndNoInventedReadOrFile() {
        gateway.outputBytes=new byte[0];
        var command=new ExecuteSandboxProcessCommand(new SandboxExecutionAuthority.System(SCOPE,"FILE_PARSE_STAGE",null,"sandbox-system:FILE_PARSE_STAGE"),
                "FILE_PARSE_STAGE","request-1","file-parse-python",2,"file-parse-small",3,"file-parse-cloud-function",4,processSpec(),
                List.of(),Set.of("empty.json"),Duration.ofSeconds(30),"native-empty-capture");
        var result=facade.captureAndWait(command,new SandboxExecutionLimits(NOW.plusSeconds(10),1024,1024,128));
        assertThat(result.outputs()).singleElement().satisfies(output -> {
            assertThat(output.statOperationId()).isPositive();assertThat(output.readOperationIds()).isEmpty();assertThat(output.bytes()).isEmpty();
        });
        assertThat(artifactPort.stagingRequests).isEmpty();assertThat(artifactPort.outputRequests).isEmpty();
    }

    private static SandboxProcessSpec processSpec() {
        return new SandboxProcessSpec(
                "python",
                List.of("parse.py"),
                new SandboxWorkspacePath("workspace"),
                Map.of(),
                new SandboxProcessLimits(1, 256 * 1024 * 1024L, 4096L, Duration.ofSeconds(30)));
    }

    private static SandboxRuntimeProperties properties() {
        SandboxRuntimeProperties properties = new SandboxRuntimeProperties();
        properties.getExecution().setPollInterval(Duration.ofMillis(1));
        SandboxRuntimeProperties.Execution.SystemActor actor = new SandboxRuntimeProperties.Execution.SystemActor();
        actor.setTemplateCode("file-parse-python");
        actor.setTemplateVersion(2);
        actor.setProfileCode("file-parse-small");
        actor.setProfileVersion(3);
        actor.setProviderRouteCode("file-parse-cloud-function");
        actor.setProviderRouteVersion(4);
        actor.setMaximumWait(Duration.ofSeconds(30));
        actor.setMaximumInlineOutputBytes(4096L);
        properties.getExecution().setSystemActors(Map.of("FILE_PARSE_STAGE", actor));
        return properties;
    }

    private static final class RecordingSandboxGateway implements SandboxGateway {
        private final InMemoryInstanceRepository instances;
        private final InMemoryOperationRepository operations;
        private final InMemoryProcessRepository processes;
        private final List<String> calls = new ArrayList<>();
        private final List<io.saasforge.sandbox.application.SandboxMetadataSelection> selections = new ArrayList<>();
        private final List<CreateSandboxCommand> createCommands = new ArrayList<>();
        private final List<SandboxFileWriteRequest> fileWrites = new ArrayList<>();
        private final Map<Long, io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileReadRequest> reads = new LinkedHashMap<>();
        private byte[] outputBytes = "result-bytes".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        private int runningWaitPolls;
        private Runnable afterPendingTermination;
        private final List<Duration> waitTimeouts = new ArrayList<>();
        private SandboxOperationStatus waitStatus = SandboxOperationStatus.SUCCEEDED;
        private long nextOperationId = 200L;

        private RecordingSandboxGateway(
                InMemoryInstanceRepository instances,
                InMemoryOperationRepository operations,
                InMemoryProcessRepository processes
        ) {
            this.instances = instances;
            this.operations = operations;
            this.processes = processes;
        }

        @Override
        public boolean supportsSelectedCreation() {return true;}

        @Override
        public SandboxInstanceView createSelected(CreateSandboxCommand command, io.saasforge.sandbox.application.SandboxMetadataSelection selection) {
            selections.add(selection);
            return create(command);
        }

        @Override
        public InlineExecutionCreation createForInlineExecution(CreateSandboxCommand command) {
            boolean created = instances.findCreation(command.scope(), command.idempotencyKey()).isEmpty();
            return new InlineExecutionCreation(create(command), created);
        }

        @Override
        public SandboxOperationView writeInlineInput(SandboxOperationCommand command, SandboxInlineInputWrite input) {
            var instance = instances.findById(command.scope(), command.sandboxId()).orElseThrow();
            if (instance.fencingToken() != input.witness().fence()) throw new IllegalStateException("stale inline input fence");
            return operate(command);
        }

        @Override
        public SandboxInstanceView create(CreateSandboxCommand command) {
            calls.add("create");
            var existing = operations.findByIdempotencyKey(command.scope(), 101L, command.idempotencyKey());
            if (existing.isPresent()) {
                var original = createCommands.stream().filter(created -> command.idempotencyKey().equals(created.idempotencyKey()))
                        .findFirst().orElseThrow();
                if (!original.equals(command)) {
                    throw new IllegalStateException("fixture creation digest conflict");
                }
                return instanceView(instances.findById(command.scope(), 101L).orElseThrow());
            }
            createCommands.add(command);
            var actor = command.actor();
            instances.reserveCreation(new SandboxInstanceRepository.SandboxCreationIdentity(command.scope(), command.idempotencyKey(),
                    io.saasforge.sandbox.application.SandboxOperationFactory.creationIdentityDigest(command),
                    101L, actor.actorType(), actor.actorId(), actor.executionReference(), NOW));
            SandboxInstance instance = instance(command.scope(), 101L, command.ownerType(), command.ownerRef());
            instances.insert(instance);
            var operation = operation(++nextOperationId, command.scope(), 101L, SandboxOperationType.SANDBOX_CREATE,
                    command.idempotencyKey(), SandboxOperationStatus.SUCCEEDED, null);
            if ("SYS_USER".equals(command.actor().actorType())) {
                operation.recordOrigin(new SandboxOperationOrigin("SYS_USER", command.actor().actorId(), null, "SANDBOX_CREATE"));
            }
            operations.insert(operation, "{}");
            return instanceView(instance);
        }

        @Override
        public SandboxProcessView startProcess(StartSandboxProcessCommand command) {
            calls.add("start");
            SandboxProcess process = SandboxProcess.reconstitute(
                    102L,
                    command.scope(),
                    command.sandboxId(),
                    ++nextOperationId,
                    DIGEST,
                    "provider-process",
                    SandboxProcessStatus.RUNNING,
                    null,
                    NOW,
                    NOW,
                    1L);
            processes.insert(process);
            operations.insert(operation(
                    nextOperationId,
                    command.scope(),
                    command.sandboxId(),
                    SandboxOperationType.PROCESS_START,
                    command.idempotencyKey(),
                    SandboxOperationStatus.SUCCEEDED,
                    null),
                    "{}");
            return new SandboxProcessView(
                    process.id(),
                    process.sandboxId(),
                    process.status(),
                    command.executable(),
                    process.exitCode(),
                    process.createdAt(),
                    process.updatedAt());
        }

        @Override
        public SandboxProcessView recoverAcceptedProcessStart(StartSandboxProcessCommand command) {
            var operation = operations.findByIdempotencyKey(command.scope(), command.sandboxId(), command.idempotencyKey()).orElseThrow();
            assertThat(operation.operationType()).isEqualTo(SandboxOperationType.PROCESS_START);
            var process = processes.findById(command.scope(), 102L).orElseThrow();
            return new SandboxProcessView(process.id(), process.sandboxId(), process.status(), command.executable(),
                    process.exitCode(), process.createdAt(), process.updatedAt());
        }

        @Override
        public SandboxOperationView operate(SandboxOperationCommand command) {
            calls.add("operate:" + command.operationType());
            if (command.request() instanceof SandboxProcessWaitRequest wait) {
                waitTimeouts.add(wait.timeout());
            }
            if (command.request() instanceof SandboxFileWriteRequest write) {
                fileWrites.add(write);
            }
            SandboxError error = command.operationType() == SandboxOperationType.PROCESS_WAIT
                    && waitStatus == SandboxOperationStatus.UNKNOWN
                    ? new SandboxError(
                            "SANDBOX_PROCESS_WAIT_UNKNOWN",
                            SandboxErrorCategory.ACCEPTANCE_UNKNOWN,
                            "Sandbox process wait result is unknown",
                            true)
                    : null;
            SandboxOperation operation = operation(
                    ++nextOperationId,
                    command.scope(),
                    command.sandboxId(),
                    command.operationType(),
                    command.idempotencyKey(),
                    command.operationType() == SandboxOperationType.PROCESS_WAIT
                            ? waitStatus
                            : SandboxOperationStatus.SUCCEEDED,
                    error);
            if ("SYS_USER".equals(command.actor().actorType())) {
                operation.recordOrigin(new SandboxOperationOrigin("SYS_USER", command.actor().actorId(), null,
                        command.operationType().name()));
            }
            operations.insert(operation, "{}");
            if (command.request() instanceof io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileReadRequest read) {
                reads.put(operation.id(), read);
            }
            return operationView(operation);
        }

        @Override
        public SandboxOperationResultView operationResult(QuerySandboxOperationResultCommand command) {
            SandboxOperation operation = operations.findById(command.scope(), command.operationId()).orElseThrow();
            if (operation.operationType() == SandboxOperationType.FILE_STAT) {
                return result(operation, "FILE_STAT", Map.of(
                        "path", "workspace/result.json",
                        "type", "file",
                        "sizeBytes", outputBytes.length,
                        "digest", digest(outputBytes)));
            }
            if (operation.operationType() == SandboxOperationType.FILE_READ) {
                var read = reads.get(operation.id());
                int end = Math.min(outputBytes.length, Math.toIntExact(read.offset()) + read.maximumBytes());
                byte[] chunk = java.util.Arrays.copyOfRange(outputBytes, Math.toIntExact(read.offset()), end);
                return result(operation, "FILE_READ", Map.of(
                        "bytesBase64",
                        Base64.getEncoder().encodeToString(chunk),
                        "offset", read.offset(),
                        "chunkDigest", digest(chunk),
                        "eof", end == outputBytes.length));
            }
            if (operation.operationType() == SandboxOperationType.PROCESS_WAIT && runningWaitPolls-- > 0) {
                return result(operation, "PROCESS", Map.of("status", "RUNNING"));
            }
            return result(operation, "PROCESS", Map.of("status", "EXITED", "exitCode", 0));
        }

        @Override
        public SandboxInstanceView requestTerminate(RequestSandboxTerminateCommand command) {
            calls.add("terminate");
            var operation = operation(++nextOperationId, command.scope(), command.sandboxId(),
                    SandboxOperationType.SANDBOX_KILL, command.idempotencyKey(), afterPendingTermination == null
                            ? SandboxOperationStatus.SUCCEEDED : SandboxOperationStatus.PENDING, null);
            if ("SYS_USER".equals(command.actor().actorType())) {
                operation.recordOrigin(new SandboxOperationOrigin("SYS_USER", command.actor().actorId(), null, command.reason()));
            }
            operations.insert(operation, "{}");
            var instance = instances.findById(command.scope(), command.sandboxId()).orElseThrow();
            instance.transitionTo(SandboxInstanceStatus.TERMINATING, NOW, instance.fencingToken());
            if (afterPendingTermination != null) {
                afterPendingTermination.run();
                return instanceView(instance);
            }
            instance.transitionTo(SandboxInstanceStatus.TERMINATED, NOW, instance.fencingToken());
            return new SandboxInstanceView(
                    command.sandboxId(),
                    command.scope(),
                    SandboxInstanceStatus.TERMINATED,
                    "FILE_PARSE_STAGE",
                    "request-1",
                    "file-parse-python",
                    2,
                    "file-parse-small",
                    3,
                    "cloud-function",
                    "v1",
                    Optional.of("scope-tag"),
                    Optional.of(NOW.plusSeconds(3600)),
                    NOW,
                    NOW);
        }

        @Override
        public SandboxInstanceView inspect(InspectSandboxCommand command) {
            throw new UnsupportedOperationException();
        }

        @Override
        public SandboxInstanceView renew(RenewSandboxCommand command) {
            throw new UnsupportedOperationException();
        }

        @Override
        public SandboxInstanceView pause(PauseSandboxCommand command) {
            throw new UnsupportedOperationException();
        }

        @Override
        public SandboxInstanceView resume(ResumeSandboxCommand command) {
            throw new UnsupportedOperationException();
        }

        @Override
        public SandboxOperationView reconcile(ReconcileSandboxOperationCommand command) {
            throw new UnsupportedOperationException();
        }
    }

    private static final class InMemoryInstanceRepository implements SandboxInstanceRepository {
        @Override
        public SandboxCreationIdentity reserveCreation(SandboxCreationIdentity request) {
            var existing = creations.putIfAbsent(request.idempotencyKey(), request);
            return existing == null ? request : existing;
        }

        @Override
        public Optional<SandboxCreationIdentity> findCreation(SandboxRuntimeScope scope, String key) {
            return Optional.ofNullable(creations.get(key)).filter(identity -> scope.equals(identity.scope()));
        }

        private final Map<String, SandboxCreationIdentity> creations = new LinkedHashMap<>();
        @Override
        public java.util.Map<io.saasforge.sandbox.core.runtime.SandboxInstanceStatus, Long> countPlatformInstances(String providerCode) {
            throw new AssertionError("Unused test capability: SandboxInstanceRepository.countPlatformInstances");
        }




        private final Map<Long, SandboxInstance> rows = new LinkedHashMap<>();

        @Override
        public Optional<SandboxInstance> findById(SandboxRuntimeScope scope, Long id) {
            return Optional.ofNullable(rows.get(key(scope, id)));
        }

        @Override
        public Optional<SandboxInstance> findByIdForUpdate(SandboxRuntimeScope scope, Long id) {
            return findById(scope, id);
        }

        @Override
        public List<SandboxInstance> findExpiredLive(Instant now, int limit) {
            return List.of();
        }

        @Override
        public List<SandboxInstance> findPhysicalSessionsDue(Instant now, Instant renewBefore, int limit) {
            return List.of();
        }

        @Override
        public List<SandboxInstance> findPage(
                SandboxRuntimeScope scope,
                SandboxInstanceStatus status,
                String providerCode,
                String ownerType,
                String ownerRef,
                Instant createdBefore,
                Long idBefore,
                int limit
        ) {
            return rows.values().stream()
                    .filter(row -> row.scope().equals(scope))
                    .sorted(Comparator.comparing(SandboxInstance::createdAt).reversed())
                    .limit(limit)
                    .toList();
        }

        @Override
        public void insert(SandboxInstance aggregate) {
            rows.put(key(aggregate.scope(), aggregate.id()), aggregate);
        }

        @Override
        public boolean updateIfVersionMatches(SandboxInstance next, long expectedVersionNo) {
            return false;
        }

        @Override
        public boolean updateProviderSessionIfMatches(
                SandboxInstance next,
                long expectedVersionNo,
                long expectedFencingToken,
                long expectedProviderSessionVersion,
                String expectedProviderSessionDigest
        ) {
            throw new UnsupportedOperationException();
        }
    }

    private static final class InMemoryOperationRepository implements SandboxOperationRepository {
        @Override
        public java.util.Optional<io.saasforge.sandbox.core.runtime.SandboxOperation> findLatestByType(io.saasforge.sandbox.core.scope.SandboxRuntimeScope scope, Long sandboxId,
            io.saasforge.sandbox.core.runtime.SandboxOperationType type) {
            throw new AssertionError("Unused test capability: SandboxOperationRepository.findLatestByType");
        }
        @Override
        public boolean existsUnresolvedByType(io.saasforge.sandbox.core.scope.SandboxRuntimeScope scope, Long sandboxId,
            io.saasforge.sandbox.core.runtime.SandboxOperationType type) {
            throw new AssertionError("Unused test capability: SandboxOperationRepository.existsUnresolvedByType");
        }
        @Override
        public boolean existsDefinitiveFailureByType(io.saasforge.sandbox.core.scope.SandboxRuntimeScope scope, Long sandboxId,
            io.saasforge.sandbox.core.runtime.SandboxOperationType type) {
            throw new AssertionError("Unused test capability: SandboxOperationRepository.existsDefinitiveFailureByType");
        }
        @Override
        public java.util.List<io.saasforge.sandbox.core.runtime.SandboxOperation> findPageBySandboxId(
            io.saasforge.sandbox.core.scope.SandboxRuntimeScope scope, Long sandboxId, Long beforeId, int limit) {
            throw new AssertionError("Unused test capability: SandboxOperationRepository.findPageBySandboxId");
        }






        private final Map<Long, SandboxOperation> rows = new LinkedHashMap<>();
        private Runnable afterRead;
        private final List<String> terminateWaitKeys = new ArrayList<>();

        @Override
        public Optional<SandboxOperation> findById(SandboxRuntimeScope scope, Long id) {
            if (afterRead != null) afterRead.run();
            return Optional.ofNullable(rows.get(key(scope, id)));
        }

        @Override
        public Optional<SandboxOperation> findByIdForUpdate(SandboxRuntimeScope scope, Long id) {
            return findById(scope, id);
        }

        @Override
        public Optional<String> findTypedRequestJson(SandboxRuntimeScope scope, Long id) {
            return Optional.empty();
        }

        @Override
        public List<SandboxOperation> findUnknown(int limit) {
            return List.of();
        }

        @Override
        public Optional<SandboxOperation> findByIdempotencyKey(SandboxRuntimeScope scope, Long instanceId, String idempotencyKey) {
            return rows.values().stream()
                    .filter(row -> row.scope().equals(scope))
                    .filter(row -> row.sandboxId().equals(instanceId))
                    .filter(row -> row.idempotencyKey().equals(idempotencyKey))
                    .peek(row -> {
                        if (row.operationType() == SandboxOperationType.SANDBOX_KILL) {
                            terminateWaitKeys.add(idempotencyKey);
                        }
                    })
                    .findFirst();
        }

        @Override
        public void insert(SandboxOperation aggregate, String requestJson) {
            rows.put(key(aggregate.scope(), aggregate.id()), aggregate);
        }

        @Override
        public boolean updateIfVersionMatches(SandboxOperation next, long expectedVersionNo) {
            return false;
        }

        @Override
        public boolean advanceProviderEffect(
                SandboxRuntimeScope scope,
                Long operationId,
                long expectedEffectVersion,
                io.saasforge.sandbox.core.runtime.SandboxProviderEffectPhase expectedPhase,
                io.saasforge.sandbox.core.runtime.SandboxProviderEffectPhase nextPhase,
                String providerReferenceDigest,
                Instant now
        ) {
            SandboxOperation operation = rows.get(key(scope, operationId));
            return operation != null && operation.advanceProviderEffect(
                    expectedEffectVersion,
                    expectedPhase,
                    nextPhase,
                    providerReferenceDigest,
                    now
            );
        }
    }

    private static final class InMemoryProcessRepository implements SandboxProcessRepository {
        @Override
        public java.util.List<io.saasforge.sandbox.core.runtime.SandboxProcess> findPageBySandboxId(
            io.saasforge.sandbox.core.scope.SandboxRuntimeScope scope, Long sandboxId, Long beforeId, int limit) {
            throw new AssertionError("Unused test capability: SandboxProcessRepository.findPageBySandboxId");
        }



        private final Map<Long, SandboxProcess> rows = new LinkedHashMap<>();

        @Override
        public Optional<SandboxProcess> findById(SandboxRuntimeScope scope, Long id) {
            return Optional.ofNullable(rows.get(key(scope, id)));
        }

        @Override
        public Optional<SandboxProcess> findByIdForUpdate(SandboxRuntimeScope scope, Long id) {
            return findById(scope, id);
        }

        @Override
        public List<SandboxProcess> findBySandboxId(SandboxRuntimeScope scope, Long sandboxId, int limit) {
            return rows.values().stream()
                    .filter(row -> row.scope().equals(scope))
                    .filter(row -> row.sandboxId().equals(sandboxId))
                    .limit(limit)
                    .toList();
        }

        @Override
        public void insert(SandboxProcess aggregate) {
            rows.put(key(aggregate.scope(), aggregate.id()), aggregate);
        }

        @Override
        public boolean updateIfVersionMatches(SandboxProcess next, long expectedVersionNo) {
            return false;
        }
    }

    private static final class RecordingArtifactPort implements SandboxArtifactPort {
        private boolean corruptRead;
        private boolean failArchiveOnce;
        private boolean recoverArchives;
        private final List<Long> recoveredTerminationIds = new ArrayList<>();
        private final List<SandboxArtifactStagingRequest> stagingRequests = new ArrayList<>();
        private final List<SandboxArtifactInputRequest> inputRequests = new ArrayList<>();
        private RuntimeException stagingFailure;
        private boolean managedInputs;
        private Runnable beforeStage = () -> { };
        private Runnable afterInputRead = () -> { };

        @Override
        public boolean supportsManagedInputStaging() {
            return managedInputs;
        }
        private final List<SandboxArtifactOutputRequest> outputRequests = new ArrayList<>();
        private final Map<String, byte[]> bytesByFileCode = new LinkedHashMap<>();

        @Override
        public SandboxArtifactReference stageInput(SandboxRuntimeScope scope, SandboxArtifactStagingRequest request) {
            if (stagingFailure != null) throw stagingFailure;
            stagingRequests.add(request);
            beforeStage.run();
            byte[] bytes = readAll(request.source());
            String fileCode = "staged-" + safeFileCode(request.workspacePath().value());
            bytesByFileCode.put(fileCode, bytes);
            return new SandboxArtifactReference(
                    501L,
                    request.sandboxId(),
                    request.role(),
                    request.workspacePath(),
                    fileCode,
                    request.contentType(),
                    request.sizeBytes(),
                    request.digest());
        }

        @Override
        public SandboxArtifactSource authorizeInput(SandboxRuntimeScope scope, SandboxArtifactInputRequest request) {
            inputRequests.add(request);
            afterInputRead.run();
            return new ByteArraySource(
                    corruptRead ? new byte[]{9, 9, 9} : bytesByFileCode.get(request.reference().fileCode()),
                    request.reference().digest());
        }

        @Override
        public SandboxArtifactReference archiveOutput(SandboxRuntimeScope scope, SandboxArtifactOutputRequest request) {
            outputRequests.add(request);
            readAll(request.source());
            if (failArchiveOnce) {
                failArchiveOnce = false;
                throw new IllegalStateException("fixture workspace publication failed");
            }
            return new SandboxArtifactReference(
                    601L,
                    request.sandboxId(),
                    request.role(),
                    request.workspacePath(),
                    "archived-" + safeFileCode(request.workspacePath().value()),
                    request.contentType(),
                    request.sizeBytes(),
                    request.digest());
        }
        @Override
        public boolean supportsConfirmedOutputRecovery() {
            return recoverArchives;
        }

        @Override
        public SandboxArtifactReference recoverConfirmedOutput(SandboxRuntimeScope scope, SandboxArtifactOutputRequest request,
                Long terminationOperationId) {
            recoveredTerminationIds.add(terminationOperationId);
            return archiveOutput(scope, request);
        }
    }

    private record ByteArraySource(byte[] bytes, String digest) implements SandboxArtifactSource {

        private ByteArraySource {
            bytes = bytes.clone();
        }

        @Override
        public InputStream openStream() {
            return new ByteArrayInputStream(bytes);
        }

        @Override
        public long sizeBytes() {
            return bytes.length;
        }

        @Override
        public void close() {
        }
    }

    private static SandboxInstance instance(SandboxRuntimeScope scope, Long id, String ownerType, String ownerRef) {
        return SandboxInstance.reconstitute(
                id,
                scope,
                ownerType,
                ownerRef,
                "file-parse-python",
                2,
                DIGEST,
                "file-parse-small",
                3,
                DIGEST,
                "cloud-function",
                "v1",
                DIGEST,
                "{}",
                "application/json",
                "binding-cipher",
                DIGEST,
                NOW,
                "scope-tag",
                "provider-sandbox",
                DIGEST,
                null,
                null,
                null,
                0L,
                SandboxInstanceStatus.RUNNING,
                1L,
                1L,
                NOW.plusSeconds(3600),
                NOW,
                NOW);
    }

    private static SandboxOperation operation(
            Long id,
            SandboxRuntimeScope scope,
            Long sandboxId,
            SandboxOperationType type,
            String idempotencyKey,
            SandboxOperationStatus status,
            SandboxError error
    ) {
        return SandboxOperation.reconstitute(
                id,
                scope,
                sandboxId,
                type,
                DIGEST,
                idempotencyKey,
                status,
                error,
                1L,
                1L,
                NOW,
                NOW);
    }

    private static SandboxInstanceView instanceView(SandboxInstance instance) {
        return new SandboxInstanceView(
                instance.id(),
                instance.scope(),
                instance.status(),
                instance.ownerType(),
                instance.ownerRef(),
                instance.templateCode(),
                instance.templateVersion(),
                instance.profileCode(),
                instance.profileVersion(),
                instance.providerCode(),
                instance.protocolVersion(),
                instance.providerScopeTag(),
                Optional.of(instance.expiresAt()),
                instance.createdAt(),
                instance.updatedAt());
    }

    private static SandboxOperationView operationView(SandboxOperation operation) {
        return new SandboxOperationView(
                operation.id(),
                operation.sandboxId(),
                operation.operationType(),
                operation.status(),
                operation.idempotencyKey(),
                operation.canonicalRequestDigest(),
                Optional.ofNullable(operation.error()),
                operation.createdAt(),
                operation.updatedAt());
    }

    private static SandboxOperationResultView result(
            SandboxOperation operation,
            String kind,
            Map<String, Object> payload
    ) {
        return new SandboxOperationResultView(
                operation.id(),
                operation.scope(),
                operation.sandboxId(),
                operation.operationType() == SandboxOperationType.PROCESS_WAIT ? Optional.of(102L) : Optional.empty(),
                operation.operationType(),
                kind,
                payload,
                DIGEST,
                NOW);
    }

    private static byte[] readAll(SandboxArtifactSource source) {
        try (source; InputStream input = source.openStream()) {
            return input.readAllBytes();
        } catch (IOException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static String safeFileCode(String path) {
        return path.replace('/', '-').replace('.', '-');
    }

    private static long key(SandboxRuntimeScope scope, Long id) {
        return scope.tenantId() * 1_000_000_000L + scope.sourceAppId() * 1_000_000L + id;
    }

    private static String digest(byte[] bytes) {
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256").digest(bytes);
            return "sha256:" + java.util.HexFormat.of().formatHex(digest);
        } catch (java.security.NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
