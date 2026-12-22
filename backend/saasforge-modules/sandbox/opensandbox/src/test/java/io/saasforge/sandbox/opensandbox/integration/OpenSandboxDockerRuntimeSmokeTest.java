package io.saasforge.sandbox.opensandbox.integration;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.sandbox.core.runtime.SandboxInstanceStatus;
import io.saasforge.sandbox.core.runtime.SandboxLeaseLostException;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.runtime.SandboxProviderEffectPhase;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.opensandbox.OpenSandboxMetadataTagCodec;
import io.saasforge.sandbox.opensandbox.OpenSandboxProviderBindingCodec;
import io.saasforge.sandbox.opensandbox.OpenSandboxRuntimeEndpointResolver;
import io.saasforge.sandbox.opensandbox.OpenSandboxSandboxProvider;
import io.saasforge.sandbox.opensandbox.OpenSandboxSdkAdapter;
import io.saasforge.sandbox.opensandbox.OpenSandboxSessionMaterialCodec;
import io.saasforge.sandbox.opensandbox.OpenSandboxSnapshotReferenceCodec;
import io.saasforge.sandbox.port.SandboxProviderCredentialPort;
import io.saasforge.sandbox.port.SandboxProviderCredentialReference;
import io.saasforge.sandbox.provider.SandboxPreparedProviderBinding;
import io.saasforge.sandbox.provider.SandboxProviderCredentialDeriver;
import io.saasforge.sandbox.provider.SandboxPortHttpRequest;
import io.saasforge.sandbox.provider.SandboxPortHttpResponse;
import io.saasforge.sandbox.provider.SandboxProviderEffectRecorder;
import io.saasforge.sandbox.provider.SandboxProviderEffectState;
import io.saasforge.sandbox.provider.SandboxExecutionPolicy;
import io.saasforge.sandbox.provider.SandboxProviderOperationIdentity;
import io.saasforge.sandbox.provider.SandboxProviderOperationResult;
import io.saasforge.sandbox.provider.SandboxProviderPreparationContext;
import io.saasforge.sandbox.provider.SandboxProviderRequestContext;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxCreateProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileListRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileReadRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileStatRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileWriteRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxInspectProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxKillProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxPauseProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxPortLeaseReference;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxPortPolicy;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxPortExposeRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxPortResolveRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxPortRevokeRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessAttachRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessInputRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessLimits;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessResizeRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessStartRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessWaitRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderInstanceReference;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderInstanceSelector;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderListRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderPortTarget;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderSnapshotReference;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxRenewProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxResumeProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxSnapshotCreateRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxSnapshotRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxSnapshotRestoreRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxUsageReadRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxWorkspacePath;
import io.saasforge.sandbox.provider.SandboxProviderResultPayload;
import io.saasforge.sandbox.provider.SandboxProviderSessionMaterial;
import io.saasforge.sandbox.provider.SandboxProviderSessionUpdate;
import io.saasforge.sandbox.provider.SandboxProviderUsage;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxFileReadResult;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxFileWatch;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileWatchRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileWatchAction;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProviderInstanceView;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProviderProcessView;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProviderSnapshotView;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxPortLeaseView;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProcessAttachment;
import io.saasforge.sandbox.sessionruntime.DefaultSandboxFunctionRuntimeClient;
import io.saasforge.sandbox.sessionruntime.SandboxFunctionRuntimeCodec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@EnabledIfEnvironmentVariable(named = "OPEN_SANDBOX_REAL_TEST", matches = "true")
class OpenSandboxDockerRuntimeSmokeTest {

    private static final SandboxRuntimeScope SCOPE = new SandboxRuntimeScope(801L, 802L);
    private static final String DIGEST = "sha256:" + "a".repeat(64);

    private final long sandboxId = Math.max(1L, System.currentTimeMillis());
    private final AtomicLong operationIds = new AtomicLong(sandboxId + 100L);
    private final ObjectMapper objectMapper = new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build();
    private final OpenSandboxSandboxProvider provider = provider();
    private SandboxPreparedProviderBinding binding;
    private SandboxProviderSessionMaterial sessionMaterial;

    @Test
    void javaSdkServerDockerAndSessionRuntimeSurviveServerRestartWithoutScopeLeakage() throws Exception {
        SandboxCreateProviderRequest create = new SandboxCreateProviderRequest(
                sandboxId,
                DIGEST,
                DIGEST,
                Duration.ofMinutes(10),
                new SandboxExecutionPolicy(true, false));
        Instant now = Instant.now();
        binding = provider.prepareCreateBinding(
                new SandboxProviderPreparationContext(
                        SCOPE,
                        sandboxId,
                        operationIds.incrementAndGet(),
                        DIGEST,
                        "opensandbox-real-prepare",
                        now,
                        now.plusSeconds(90),
                        routeSnapshot()),
                create);

        SandboxProviderInstanceReference reference = null;
        String physicalSnapshotId = null;
        try {
            SandboxProviderRequestContext createContext = context(SCOPE, SandboxOperationType.SANDBOX_CREATE);
            SandboxProviderInstanceView instance = payload(
                    provider.create(createContext, create),
                    SandboxProviderInstanceView.class);
            reference = instance.reference();
            assertThat(instance.status()).isEqualTo(SandboxInstanceStatus.RUNNING);
            // Replay the original identity without a persisted session, as after a local CAS failure.
            SandboxProviderInstanceView recovered = payload(provider.reconcileCreate(createContext, create),
                    SandboxProviderInstanceView.class);
            assertThat(recovered.reference()).isEqualTo(reference);
            assertThat(provider.health(context(SCOPE, SandboxOperationType.USAGE_READ)).healthy()).isTrue();

            byte[] marker = "opensandbox-real-gate".getBytes(StandardCharsets.UTF_8);
            SandboxWorkspacePath markerPath = new SandboxWorkspacePath("work/marker.txt");
            completed(provider.write(
                    context(SCOPE, SandboxOperationType.FILE_WRITE),
                    new SandboxFileWriteRequest(
                            reference,
                            markerPath,
                            marker,
                            0,
                            digest(marker),
                            true,
                            digest(marker))));
            assertThat(provider.list(context(SCOPE, SandboxOperationType.FILE_LIST),
                    new SandboxFileListRequest(reference, new SandboxWorkspacePath("work"), 100)))
                    .extracting(entry -> entry.path().value()).contains("work/marker.txt");
            assertThat(provider.stat(context(SCOPE, SandboxOperationType.FILE_STAT),
                    new SandboxFileStatRequest(reference, markerPath)).sizeBytes()).isEqualTo(marker.length);

            SandboxWorkspacePath watchedPath = new SandboxWorkspacePath("work");
            SandboxFileWatch watch = payload(provider.watch(context(SCOPE, SandboxOperationType.FILE_WATCH),
                    new SandboxFileWatchRequest(reference, watchedPath, true, SandboxFileWatchAction.CREATE,
                            Optional.empty(), 0, Duration.ZERO)), SandboxFileWatch.class);
            SandboxWorkspacePath watchedFile = new SandboxWorkspacePath("work/watched.txt");
            completed(provider.write(context(SCOPE, SandboxOperationType.FILE_WRITE), new SandboxFileWriteRequest(
                    reference, watchedFile, marker, 0, digest(marker), true, digest(marker))));
            SandboxFileWatch changes = payload(provider.watch(context(SCOPE, SandboxOperationType.FILE_WATCH),
                    new SandboxFileWatchRequest(reference, watchedPath, true, SandboxFileWatchAction.POLL,
                            Optional.of(watch.watchId()), 0, Duration.ofSeconds(2))), SandboxFileWatch.class);
            assertThat(changes.events()).extracting(event -> event.path().value()).contains("work/watched.txt");
            assertThat(changes.gap()).isFalse();
            payload(provider.watch(context(SCOPE, SandboxOperationType.FILE_WATCH),
                    new SandboxFileWatchRequest(reference, watchedPath, true, SandboxFileWatchAction.CLOSE,
                            Optional.of(watch.watchId()), 0, Duration.ZERO)), SandboxFileWatch.class);

            long processId = operationIds.incrementAndGet();
            SandboxProviderProcessView process = payload(
                    provider.start(
                            context(SCOPE, SandboxOperationType.PROCESS_START),
                            new SandboxProcessStartRequest(
                                    reference,
                                    processId,
                                    "/bin/sh",
                                    List.of("-lc", "test ! -e /var/run/docker.sock; "
                                            + "test -z \"$OPENSANDBOX_SERVER_API_KEY\"; "
                                            + "test -z \"$SANDBOX_RUNTIME_TOKEN\"; "
                                    + "printf '%s:%s' \"$(id -u)\" \"$(id -g)\" > identity.txt; "
                                    + "cp marker.txt copied.txt"),
                                    new SandboxWorkspacePath("work"),
                                    Map.of(),
                                    new SandboxProcessLimits(
                                            1,
                                            128L * 1024L * 1024L,
                                            1024L * 1024L,
                                            Duration.ofSeconds(15)),
                                    false)),
                    SandboxProviderProcessView.class);
            SandboxProviderProcessView exited = payload(
                    provider.waitForExit(
                            context(SCOPE, SandboxOperationType.PROCESS_WAIT),
                            new SandboxProcessWaitRequest(
                                    reference,
                                    processId,
                                    process.processReference(),
                                    Duration.ofSeconds(20))),
                    SandboxProviderProcessView.class);
            assertThat(exited.exitCode()).isZero();
            assertThat(provider.read(
                    context(SCOPE, SandboxOperationType.FILE_READ),
                    new SandboxFileReadRequest(reference, new SandboxWorkspacePath("work/copied.txt"), 0, 1024)).bytes())
                    .isEqualTo(marker);
            SandboxFileReadResult identity = provider.read(
                    context(SCOPE, SandboxOperationType.FILE_READ),
                    new SandboxFileReadRequest(reference, new SandboxWorkspacePath("work/identity.txt"), 0, 64));
            String[] runtimeIdentity = new String(identity.bytes(), StandardCharsets.UTF_8).trim().split(":");
            assertThat(runtimeIdentity).hasSize(2);
            long runtimeUid = Long.parseLong(runtimeIdentity[0]);
            long runtimeGid = Long.parseLong(runtimeIdentity[1]);
            assertThat(runtimeUid).isEqualTo(runtimeGid).isBetween(60_000L, 1_000_059_999L);

            long ptyProcessId = operationIds.incrementAndGet();
            SandboxProviderProcessView ptyProcess = payload(
                    provider.start(
                            context(SCOPE, SandboxOperationType.PROCESS_START),
                            new SandboxProcessStartRequest(
                                    reference,
                                    ptyProcessId,
                                    "/bin/sh",
                                    List.of("-lc", "read value; printf '%s' \"$value\" > pty.txt"),
                                    new SandboxWorkspacePath("work"),
                                    Map.of(),
                                    new SandboxProcessLimits(
                                            1,
                                            128L * 1024L * 1024L,
                                            1024L * 1024L,
                                            Duration.ofSeconds(15)),
                                    true)),
                    SandboxProviderProcessView.class);
            SandboxProcessAttachment attachment = provider.attach(
                    context(SCOPE, SandboxOperationType.PROCESS_ATTACH),
                    new SandboxProcessAttachRequest(reference, ptyProcessId, ptyProcess.processReference()));
            assertThat(attachment.attached()).isTrue();
            completed(provider.resize(
                    context(SCOPE, SandboxOperationType.PROCESS_RESIZE),
                    new SandboxProcessResizeRequest(reference, ptyProcessId, ptyProcess.processReference(), 120, 40)));
            byte[] ptyInput = "opensandbox-pty\n".getBytes(StandardCharsets.UTF_8);
            completed(provider.input(
                    context(SCOPE, SandboxOperationType.PROCESS_INPUT),
                    new SandboxProcessInputRequest(
                            reference,
                            ptyProcessId,
                            ptyProcess.processReference(),
                            ptyInput,
                            0,
                            digest(ptyInput),
                            true,
                            true)));
            SandboxProviderProcessView ptyExited = payload(
                    provider.waitForExit(
                            context(SCOPE, SandboxOperationType.PROCESS_WAIT),
                            new SandboxProcessWaitRequest(
                                    reference,
                                    ptyProcessId,
                                    ptyProcess.processReference(),
                                    Duration.ofSeconds(20))),
                    SandboxProviderProcessView.class);
            assertThat(ptyExited.exitCode()).isZero();
            assertThat(provider.read(
                    context(SCOPE, SandboxOperationType.FILE_READ),
                    new SandboxFileReadRequest(reference, new SandboxWorkspacePath("work/pty.txt"), 0, 1024)).bytes())
                    .isEqualTo("opensandbox-pty".getBytes(StandardCharsets.UTF_8));

            SandboxProviderUsage usage = payload(
                    provider.usage(
                            context(SCOPE, SandboxOperationType.USAGE_READ),
                            new SandboxUsageReadRequest(reference)),
                    SandboxProviderUsage.class);
            assertThat(usage.dimensions()).containsEntry("executionBackend", "session-instance");

            SandboxProviderSnapshotView snapshot = payload(
                    provider.create(
                            context(SCOPE, SandboxOperationType.SNAPSHOT_CREATE),
                            new SandboxSnapshotCreateRequest(
                                    reference,
                                    new SandboxSnapshotRequest(false, "opensandbox-real-" + sandboxId))),
                    SandboxProviderSnapshotView.class);
            OpenSandboxSnapshotReferenceCodec.SnapshotReference snapshotReference =
                    new OpenSandboxSnapshotReferenceCodec().decode(snapshot.providerSnapshotId());
            physicalSnapshotId = snapshotReference.physicalSnapshotId();
            byte[] changed = "changed-after-snapshot".getBytes(StandardCharsets.UTF_8);
            completed(provider.write(
                    context(SCOPE, SandboxOperationType.FILE_WRITE),
                    new SandboxFileWriteRequest(
                            reference,
                            markerPath,
                            changed,
                            0,
                            digest(changed),
                            true,
                            digest(changed))));
            payload(
                    provider.restore(
                            context(SCOPE, SandboxOperationType.SNAPSHOT_RESTORE),
                            new SandboxSnapshotRestoreRequest(
                                    reference,
                                    new SandboxProviderSnapshotReference(snapshot.providerSnapshotId()),
                                    false)),
                    SandboxProviderInstanceView.class);
            assertThat(provider.read(
                    context(SCOPE, SandboxOperationType.FILE_READ),
                    new SandboxFileReadRequest(reference, markerPath, 0, 1024)).bytes())
                    .isEqualTo(marker);

            Instant renewedUntil = Instant.now().plus(Duration.ofMinutes(15));
            SandboxProviderInstanceView renewed = payload(
                    provider.renew(
                            context(SCOPE, SandboxOperationType.SANDBOX_RENEW),
                            new SandboxRenewProviderRequest(reference, renewedUntil)),
                    SandboxProviderInstanceView.class);
            assertThat(renewed.status()).isEqualTo(SandboxInstanceStatus.RUNNING);
            assertThat(renewed.expiresAt()).contains(renewedUntil);

            long serverProcessId = operationIds.incrementAndGet();
            SandboxProviderProcessView server = payload(
                    provider.start(
                            context(SCOPE, SandboxOperationType.PROCESS_START),
                            new SandboxProcessStartRequest(
                                    reference,
                                    serverProcessId,
                                    "/usr/local/bin/python3",
                                    List.of("-m", "http.server", "8765", "--bind", "127.0.0.1"),
                                    new SandboxWorkspacePath("work"),
                                    Map.of(),
                                    new SandboxProcessLimits(
                                            1,
                                            128L * 1024L * 1024L,
                                            1024L * 1024L,
                                            Duration.ofSeconds(30)),
                                    false)),
                    SandboxProviderProcessView.class);
            SandboxPortLeaseView portLease = payload(
                    provider.expose(
                            context(SCOPE, SandboxOperationType.PORT_EXPOSE),
                            new SandboxPortExposeRequest(
                                    new SandboxProviderPortTarget(reference, 8765, "http"),
                                    new SandboxPortPolicy(false, Duration.ofMinutes(5), List.of()))),
                    SandboxPortLeaseView.class);
            assertThat(provider.resolve(
                    context(SCOPE, SandboxOperationType.PORT_RESOLVE),
                    new SandboxPortResolveRequest(new SandboxPortLeaseReference(portLease.leaseId()))).leaseId())
                    .isEqualTo(portLease.leaseId());
            assertThat(eventuallyProxy(portLease.leaseId()).body()).contains("copied.txt");
            SandboxPortHttpResponse portResponse = payload(
                    provider.request(context(SCOPE, SandboxOperationType.PORT_REQUEST),
                            new SandboxPortHttpRequest(new SandboxPortLeaseReference(portLease.leaseId()),
                                    "GET", "/marker.txt", Map.of(), new byte[0], 1024)),
                    SandboxPortHttpResponse.class);
            assertThat(portResponse.statusCode()).isEqualTo(200);
            assertThat(portResponse.body()).isEqualTo(marker);
            completed(provider.revoke(
                    context(SCOPE, SandboxOperationType.PORT_REVOKE),
                    new SandboxPortRevokeRequest(new SandboxPortLeaseReference(portLease.leaseId()))));
            assertThat(proxy(portLease.leaseId()).statusCode()).isEqualTo(410);
            completed(provider.kill(
                    context(SCOPE, SandboxOperationType.PROCESS_KILL),
                    new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessKillRequest(
                            reference,
                            serverProcessId,
                            server.processReference())));

            long pressureProcessId = operationIds.incrementAndGet();
            SandboxProviderProcessView pressureProcess = payload(
                    provider.start(
                            context(SCOPE, SandboxOperationType.PROCESS_START),
                            new SandboxProcessStartRequest(
                                    reference,
                                    pressureProcessId,
                                    "/bin/sh",
                                    List.of("-lc", "for i in $(seq 1 96); do sleep 60 & done; wait"),
                                    new SandboxWorkspacePath("work"),
                                    Map.of(),
                                    new SandboxProcessLimits(
                                            1,
                                            128L * 1024L * 1024L,
                                            1024L * 1024L,
                                            Duration.ofSeconds(30)),
                                    false)),
                    SandboxProviderProcessView.class);
            Thread.sleep(300L);
            SandboxProviderProcessView pressureKilled = payload(
                    provider.kill(
                            context(SCOPE, SandboxOperationType.PROCESS_KILL),
                            new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessKillRequest(
                                    reference,
                                    pressureProcessId,
                                    pressureProcess.processReference())),
                    SandboxProviderProcessView.class);
            assertThat(pressureKilled.exitCode()).isNotZero();

            assertThat(payload(
                    provider.pause(
                            context(SCOPE, SandboxOperationType.SANDBOX_PAUSE),
                            new SandboxPauseProviderRequest(reference)),
                    SandboxProviderInstanceView.class).status()).isEqualTo(SandboxInstanceStatus.PAUSED);
            assertThat(payload(
                    provider.resume(
                            context(SCOPE, SandboxOperationType.SANDBOX_RESUME),
                            new SandboxResumeProviderRequest(reference, Optional.empty())),
                    SandboxProviderInstanceView.class).status()).isEqualTo(SandboxInstanceStatus.RUNNING);

            restartServer();
            assertThat(payload(
                    provider.inspect(
                            context(SCOPE, SandboxOperationType.SANDBOX_INSPECT),
                            new SandboxInspectProviderRequest(reference)),
                    SandboxProviderInstanceView.class).status()).isEqualTo(SandboxInstanceStatus.RUNNING);
            SandboxProviderListRequest list = new SandboxProviderListRequest(List.of(
                    new SandboxProviderInstanceSelector(
                            sandboxId,
                            Optional.of(reference),
                            binding.providerScopeTag(),
                            Optional.empty())));
            assertThat(provider.list(context(SCOPE, SandboxOperationType.SANDBOX_LIST), list)).hasSize(1);

            SandboxProviderInstanceReference finalReference = reference;
            assertThatThrownBy(() -> provider.inspect(
                    context(new SandboxRuntimeScope(801L, 803L), SandboxOperationType.SANDBOX_INSPECT),
                    new SandboxInspectProviderRequest(finalReference)))
                    .isInstanceOf(SandboxLeaseLostException.class);
            assertThatThrownBy(() -> provider.inspect(
                    context(new SandboxRuntimeScope(804L, 802L), SandboxOperationType.SANDBOX_INSPECT),
                    new SandboxInspectProviderRequest(finalReference)))
                    .isInstanceOf(SandboxLeaseLostException.class);
        } finally {
            if (reference != null) {
                completed(provider.kill(
                        context(SCOPE, SandboxOperationType.SANDBOX_KILL),
                        new SandboxKillProviderRequest(reference)));
            }
            if (sessionMaterial != null) {
                sessionMaterial.close();
                sessionMaterial = null;
            }
            if (physicalSnapshotId != null) {
                deletePhysicalSnapshot(physicalSnapshotId);
            }
        }
    }

    private OpenSandboxSandboxProvider provider() {
        byte[] credentialKey = "01234567890123456789012345678901".getBytes(StandardCharsets.UTF_8);
        OpenSandboxMetadataTagCodec tags = new OpenSandboxMetadataTagCodec();
        OpenSandboxProviderBindingCodec bindings = new OpenSandboxProviderBindingCodec(
                objectMapper,
                tags,
                new SandboxProviderCredentialDeriver(Map.of("v1", credentialKey), "v1"));
        SandboxProviderCredentialPort credentials = new SandboxProviderCredentialPort() {
        @Override
        public void validateReference(
            io.saasforge.metadata.MetadataScope routeScope,
            Long sourceAppId,
            String providerCode,
            io.saasforge.sandbox.port.SandboxProviderCredentialReference reference,
            String purpose
    ) {
            throw new AssertionError("Unused test capability: SandboxProviderCredentialPort.validateReference");
        }



            @Override
            public <T> T use(
                    SandboxRuntimeScope scope,
                    String providerCode,
                    SandboxProviderCredentialReference reference,
                    String purpose,
                    Function<byte[], T> action
            ) {
                throw new AssertionError("local no-auth gate must not resolve an OpenSandbox control-plane credential");
            }
        };
        return new OpenSandboxSandboxProvider(
                bindings,
                tags,
                new OpenSandboxSdkAdapter(java.util.Optional.of(credentials)),
                new OpenSandboxRuntimeEndpointResolver(),
                new OpenSandboxSessionMaterialCodec(objectMapper),
                new DefaultSandboxFunctionRuntimeClient(new SandboxFunctionRuntimeCodec(objectMapper)),
                java.util.Optional.of(credentials),
                Clock.systemUTC());
    }

    private String routeSnapshot() throws Exception {
        return objectMapper.writeValueAsString(Map.of(
                "apiBaseUri", requiredEnvironment("OPEN_SANDBOX_API_BASE_URI"),
                "authMode", "NONE",
                "runtimeProfile", "local-docker",
                "runtimeImageDigest", requiredEnvironment("OPEN_SANDBOX_RUNTIME_IMAGE_DIGEST"),
                "runtimePort", "8080",
                "namespace", "local"));
    }

    private SandboxProviderRequestContext context(SandboxRuntimeScope scope, SandboxOperationType type) {
        long operationId = operationIds.incrementAndGet();
        Instant issuedAt = Instant.now();
        return new SandboxProviderRequestContext(
                scope,
                new SandboxProviderOperationIdentity(
                        operationId,
                        type,
                        sandboxId,
                        "opensandbox-real-" + operationId,
                        DIGEST),
                DIGEST,
                DIGEST,
                binding,
                new Recorder(),
                Optional.ofNullable(sessionMaterial),
                Optional.empty(),
                "opensandbox-real-lease",
                1L,
                issuedAt,
                issuedAt.plusSeconds(90));
    }

    private SandboxProviderOperationResult.Completed completed(SandboxProviderOperationResult result) {
        assertThat(result).isInstanceOf(SandboxProviderOperationResult.Completed.class);
        SandboxProviderOperationResult.Completed completed = (SandboxProviderOperationResult.Completed) result;
        if (completed.sessionUpdate() instanceof SandboxProviderSessionUpdate.Replace replacement) {
            SandboxProviderSessionMaterial old = sessionMaterial;
            sessionMaterial = replacement.material();
            if (old != null && old != sessionMaterial) {
                old.close();
            }
        } else if (completed.sessionUpdate() instanceof SandboxProviderSessionUpdate.Clear) {
            if (sessionMaterial != null) {
                sessionMaterial.close();
                sessionMaterial = null;
            }
        }
        return completed;
    }

    private <T extends SandboxProviderResultPayload> T payload(
            SandboxProviderOperationResult result,
            Class<T> type
    ) {
        return type.cast(completed(result).result());
    }

    private static String requiredEnvironment(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(name + " is required by the real OpenSandbox gate");
        }
        return value;
    }

    private static String digest(byte[] value) throws Exception {
        return "sha256:" + java.util.HexFormat.of().formatHex(
                java.security.MessageDigest.getInstance("SHA-256").digest(value));
    }

    private java.net.http.HttpResponse<String> eventuallyProxy(String leaseId) throws Exception {
        java.net.http.HttpResponse<String> response = null;
        for (int attempt = 0; attempt < 30; attempt++) {
            response = proxy(leaseId);
            if (response.statusCode() == 200) {
                return response;
            }
            Thread.sleep(100L);
        }
        return response;
    }

    private java.net.http.HttpResponse<String> proxy(String leaseId) throws Exception {
        OpenSandboxSessionMaterialCodec.OpenSandboxSessionMaterial material =
                new OpenSandboxSessionMaterialCodec(objectMapper).decode(sessionMaterial);
        java.net.URI endpoint = material.runtimeEndpoint().resolve("/sandbox-ports/" + leaseId + "/");
        java.net.http.HttpRequest request = java.net.http.HttpRequest.newBuilder(endpoint)
                .timeout(Duration.ofSeconds(3))
                .header("Authorization", "Bearer " + material.runtimeBearerToken())
                .header("X-SaaSForge-Sandbox-Fence", "1")
                .GET()
                .build();
        return java.net.http.HttpClient.newHttpClient().send(
                request, java.net.http.HttpResponse.BodyHandlers.ofString());
    }

    private static void deletePhysicalSnapshot(String snapshotId) throws Exception {
        java.net.http.HttpRequest request = java.net.http.HttpRequest.newBuilder(java.net.URI.create(
                        requiredEnvironment("OPEN_SANDBOX_API_BASE_URI") + "/v1/snapshots/" + snapshotId))
                .DELETE()
                .timeout(Duration.ofSeconds(10))
                .build();
        java.net.http.HttpResponse<Void> response = java.net.http.HttpClient.newHttpClient().send(
                request, java.net.http.HttpResponse.BodyHandlers.discarding());
        assertThat(response.statusCode()).isIn(204, 404);
    }

    private static void restartServer() throws Exception {
        Process process = new ProcessBuilder(
                "docker",
                "compose",
                "-f",
                "deploy/opensandbox/compose.yaml",
                "restart",
                "server")
                .directory(repositoryRoot().toFile())
                .inheritIO()
                .start();
        assertThat(process.waitFor()).isZero();
        java.net.http.HttpClient client = java.net.http.HttpClient.newHttpClient();
        java.net.URI health = java.net.URI.create(requiredEnvironment("OPEN_SANDBOX_API_BASE_URI") + "/health");
        for (int attempt = 0; attempt < 30; attempt++) {
            try {
                var response = client.send(
                        java.net.http.HttpRequest.newBuilder(health).GET().timeout(Duration.ofSeconds(2)).build(),
                        java.net.http.HttpResponse.BodyHandlers.discarding());
                if (response.statusCode() == 200) {
                    return;
                }
            } catch (java.io.IOException ignored) {
            }
            Thread.sleep(250L);
        }
        throw new IllegalStateException("OpenSandbox Server did not recover after restart");
    }

    private static java.nio.file.Path repositoryRoot() {
        java.nio.file.Path candidate = java.nio.file.Path.of("").toAbsolutePath();
        while (candidate != null && !java.nio.file.Files.isRegularFile(candidate.resolve("backend/pom.xml"))) {
            candidate = candidate.getParent();
        }
        if (candidate == null) {
            throw new IllegalStateException("repository root not found");
        }
        return candidate;
    }

    private static final class Recorder implements SandboxProviderEffectRecorder {
        private SandboxProviderEffectState state = SandboxProviderEffectState.initial();

        @Override
        public SandboxProviderEffectState current() {
            return state;
        }

        @Override
        public SandboxProviderEffectState advance(
                long expectedVersion,
                SandboxProviderEffectPhase nextPhase,
                String providerReferenceDigest
        ) {
            assertThat(state.version()).isEqualTo(expectedVersion);
            state = state.advance(nextPhase, providerReferenceDigest);
            return state;
        }
    }
}
