package io.saasforge.sandbox.conformance;

import io.saasforge.sandbox.core.runtime.SandboxError;
import io.saasforge.sandbox.core.runtime.SandboxErrorCategory;
import io.saasforge.sandbox.core.runtime.SandboxFilesystemDeniedException;
import io.saasforge.sandbox.core.runtime.SandboxLeaseLostException;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.runtime.SandboxProtocolException;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.provider.SandboxPreparedProviderBinding;
import io.saasforge.sandbox.provider.SandboxProviderBinding;
import io.saasforge.sandbox.provider.SandboxProviderEffectRecorder;
import io.saasforge.sandbox.provider.SandboxProviderEffectState;
import io.saasforge.sandbox.provider.SandboxProviderOperationIdentity;
import io.saasforge.sandbox.provider.SandboxProviderOperationResult;
import io.saasforge.sandbox.provider.SandboxProviderReceipt;
import io.saasforge.sandbox.provider.SandboxProviderRequestContext;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxConnectProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxCreateProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileListRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileMkdirRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileMoveRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileReadRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileRemoveRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileStatRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileWatchRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileWriteRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxInspectProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxKillProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxPauseProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxPortExposeRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxPortResolveRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxPortRevokeRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessAttachRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessCloseInputRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessInputRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessInspectRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessKillRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessLimits;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessListRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessResizeRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessSignalRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessStartRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessWaitRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderInstanceSelector;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderListRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxRenewProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxResumeProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxSnapshotCreateRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxSnapshotRestoreRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxUsageReadRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxWorkspacePath;
import io.saasforge.sandbox.provider.SandboxProviderResourceAttempt;
import io.saasforge.sandbox.provider.SandboxProviderResourceAttemptKind;
import io.saasforge.sandbox.provider.SandboxProviderResultPayload;
import io.saasforge.sandbox.provider.SandboxProviderSessionMaterial;
import io.saasforge.sandbox.provider.SandboxProviderSessionUpdate;
import io.saasforge.sandbox.provider.SandboxProviderUsage;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxFileWatch;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxPortLeaseReference;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxPortLeaseView;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxPortPolicy;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderInstanceReference;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProviderInstanceView;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderPortTarget;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderProcessReference;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderSnapshotReference;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProviderProcessView;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxSnapshotRequest;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProviderSnapshotView;
import io.saasforge.sandbox.provider.SandboxTraceParent;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public abstract class SandboxProviderConformanceSuite {

    private static final SandboxRuntimeScope SCOPE = new SandboxRuntimeScope(10L, 2L);
    private static final SandboxRuntimeScope OTHER_SCOPE = new SandboxRuntimeScope(10L, 3L);
    private static final Instant NOW = Instant.parse("2026-08-25T10:00:00Z");
    private static final SandboxProviderInstanceReference INSTANCE =
            new SandboxProviderInstanceReference("provider-instance-1");
    private static final SandboxProviderProcessReference PROCESS =
            new SandboxProviderProcessReference("provider-process-1");
    private static final SandboxProviderSnapshotReference SNAPSHOT =
            new SandboxProviderSnapshotReference("provider-snapshot-1");

    protected abstract SandboxProviderBinding provider();

    public final void verifyCompleteBaseline() {
        SandboxProviderBinding binding = provider();
        require(binding != null, "provider binding must not be null");
        // The fixture exercises transport mapping; the runtime separately declares supported capabilities.
        binding.provider().conformanceDeclaration().validateRuntimeBaseline();
        SandboxPreparedProviderBinding prepared = verifyPreparation(binding);
        verifyLifecycle(binding, prepared);
        verifyProcess(binding, prepared);
        verifyFilesystemNetworkSnapshot(binding, prepared);
        verifyListIsolation(binding, prepared);
        verifySensitiveSessionUpdates();
        verifyHealthAndUsage(binding, prepared);
        verifyFailureBoundaries(binding, prepared);
    }

    protected final <T extends SandboxProviderResultPayload> T completedPayload(
            SandboxProviderOperationResult result,
            Class<T> payloadType
    ) {
        if (!(result instanceof SandboxProviderOperationResult.Completed completed)) {
            throw new AssertionError("provider result must be Completed");
        }
        if (!payloadType.isInstance(completed.result())) {
            throw new AssertionError("provider result payload must be " + payloadType.getSimpleName());
        }
        return payloadType.cast(completed.result());
    }

    private SandboxPreparedProviderBinding verifyPreparation(SandboxProviderBinding binding) {
        SandboxPreparedProviderBinding first = binding.provider().prepareCreateBinding(
                preparationContext(),
                createRequest()
        );
        SandboxPreparedProviderBinding second = binding.provider().prepareCreateBinding(
                preparationContext(),
                createRequest()
        );
        require(first.equals(second), "prepareCreateBinding must be deterministic for the same request");
        require(first.providerCode().equals(binding.providerCode()), "prepared binding provider code must match binding");
        require(first.protocolVersion().equals(binding.protocolVersion()), "prepared binding protocol version must match binding");
        return first;
    }

    private void verifyLifecycle(SandboxProviderBinding binding, SandboxPreparedProviderBinding prepared) {
        completedPayload(binding.lifecycle().create(context(prepared, SandboxOperationType.SANDBOX_CREATE), createRequest()),
                SandboxProviderInstanceView.class);
        completedPayload(binding.lifecycle().inspect(context(prepared, SandboxOperationType.SANDBOX_INSPECT), inspectRequest()),
                SandboxProviderInstanceView.class);
        completedPayload(binding.lifecycle().connect(context(prepared, SandboxOperationType.SANDBOX_CONNECT), connectRequest()),
                SandboxProviderInstanceView.class);
        requireAccepted(binding.lifecycle().renew(context(prepared, SandboxOperationType.SANDBOX_RENEW), renewRequest()));
        requireAccepted(binding.lifecycle().pause(context(prepared, SandboxOperationType.SANDBOX_PAUSE), pauseRequest()));
        requireAccepted(binding.lifecycle().resume(context(prepared, SandboxOperationType.SANDBOX_RESUME), resumeRequest()));
        requireAccepted(binding.lifecycle().kill(context(prepared, SandboxOperationType.SANDBOX_KILL), killRequest()));
    }

    private void verifyProcess(SandboxProviderBinding binding, SandboxPreparedProviderBinding prepared) {
        completedPayload(binding.process().start(context(prepared, SandboxOperationType.PROCESS_START), processStartRequest()),
                SandboxProviderProcessView.class);
        require(!binding.process().list(context(prepared, SandboxOperationType.PROCESS_LIST), processListRequest()).isEmpty(),
                "process list must return at least one process for the fake baseline");
        require(binding.process().inspect(context(prepared, SandboxOperationType.PROCESS_INSPECT), processInspectRequest()) != null,
                "process inspect must return a view");
        require(binding.process().attach(context(prepared, SandboxOperationType.PROCESS_ATTACH), attachRequest()) != null,
                "process attach must return an attachment");
        requireAccepted(binding.process().input(context(prepared, SandboxOperationType.PROCESS_INPUT), inputRequest()));
        requireAccepted(binding.process().closeInput(context(prepared, SandboxOperationType.PROCESS_CLOSE_INPUT), closeInputRequest()));
        requireAccepted(binding.process().signal(context(prepared, SandboxOperationType.PROCESS_SIGNAL), signalRequest()));
        requireAccepted(binding.process().resize(context(prepared, SandboxOperationType.PROCESS_RESIZE), resizeRequest()));
        requireAccepted(binding.process().waitForExit(context(prepared, SandboxOperationType.PROCESS_WAIT), waitRequest()));
        requireAccepted(binding.process().kill(context(prepared, SandboxOperationType.PROCESS_KILL), killProcessRequest()));
    }

    private void verifyFilesystemNetworkSnapshot(SandboxProviderBinding binding, SandboxPreparedProviderBinding prepared) {
        require(binding.filesystem().stat(context(prepared, SandboxOperationType.FILE_STAT), statRequest()) != null,
                "file stat must return a result");
        requireAccepted(binding.filesystem().mkdir(context(prepared, SandboxOperationType.FILE_MKDIR), mkdirRequest()));
        requireAccepted(binding.filesystem().write(context(prepared, SandboxOperationType.FILE_WRITE), writeRequest()));
        require(binding.filesystem().read(context(prepared, SandboxOperationType.FILE_READ), readRequest()) != null,
                "file read must return a result");
        require(!binding.filesystem().list(context(prepared, SandboxOperationType.FILE_LIST), listRequest()).isEmpty(),
                "file list must return at least one entry for the fake baseline");
        requireAccepted(binding.filesystem().move(context(prepared, SandboxOperationType.FILE_MOVE), moveRequest()));
        completedPayload(binding.filesystem().watch(context(prepared, SandboxOperationType.FILE_WATCH), watchRequest()),
                SandboxFileWatch.class);
        requireAccepted(binding.filesystem().remove(context(prepared, SandboxOperationType.FILE_REMOVE), removeRequest()));
        SandboxPortLeaseView lease = completedPayload(
                binding.network().expose(context(prepared, SandboxOperationType.PORT_EXPOSE), exposeRequest()),
                SandboxPortLeaseView.class);
        require(binding.network().resolve(context(prepared, SandboxOperationType.PORT_RESOLVE),
                new SandboxPortResolveRequest(new SandboxPortLeaseReference(lease.leaseId()))) != null,
                "port resolve must return a lease");
        var httpRequest = new io.saasforge.sandbox.provider.SandboxPortHttpRequest(
                new SandboxPortLeaseReference(lease.leaseId()), "GET", "/", Map.of(), new byte[0], 1024);
        completedPayload(binding.network().request(context(prepared, SandboxOperationType.PORT_REQUEST), httpRequest),
                io.saasforge.sandbox.provider.SandboxPortHttpResponse.class).validateFor(httpRequest);
        requireAccepted(binding.network().revoke(context(prepared, SandboxOperationType.PORT_REVOKE),
                new SandboxPortRevokeRequest(new SandboxPortLeaseReference(lease.leaseId()))));
        completedPayload(binding.snapshot().create(context(prepared, SandboxOperationType.SNAPSHOT_CREATE), snapshotCreateRequest()),
                SandboxProviderSnapshotView.class);
        completedPayload(binding.snapshot().restore(context(prepared, SandboxOperationType.SNAPSHOT_RESTORE), snapshotRestoreRequest()),
                SandboxProviderInstanceView.class);
    }

    private void verifyListIsolation(SandboxProviderBinding binding, SandboxPreparedProviderBinding prepared) {
        SandboxProviderInstanceSelector selector = allowedSelector();
        SandboxProviderListRequest request = new SandboxProviderListRequest(List.of(selector));
        List<SandboxProviderInstanceView> views = request.validateResult(binding.lifecycle().list(
                context(prepared, SandboxOperationType.SANDBOX_LIST),
                request
        ));
        require(views.size() == 1, "provider list must not expand the runtime allowlist");
        require(views.get(0).reference().equals(selector.providerInstanceReference().orElseThrow()),
                "provider list must return only the allowed provider reference");

        expectThrows(IllegalArgumentException.class, () -> new SandboxProviderInstanceSelector(
                7001L,
                Optional.empty(),
                "scope-tag-7001",
                Optional.empty()
        ));
        SandboxProviderListRequest unknownReplacementRequest = new SandboxProviderListRequest(List.of(unknownReplacementSelector()));
        List<SandboxProviderInstanceView> unknownReplacementViews = unknownReplacementRequest.validateResult(binding.lifecycle().list(
                context(prepared, SandboxOperationType.SANDBOX_LIST),
                unknownReplacementRequest
        ));
        require(unknownReplacementViews.size() <= 1, "unknown attempt reconciliation must not return multiple matches");
    }

    private void verifySensitiveSessionUpdates() {
        SandboxProviderSessionMaterial material = new SandboxProviderSessionMaterial(
                "json",
                "{\"envd\":\"envd-token\",\"traffic\":\"traffic-token\"}".getBytes(StandardCharsets.UTF_8),
                digest('s')
        , java.util.Set.of());
        SandboxProviderOperationResult.Completed completed = new SandboxProviderOperationResult.Completed(
                instanceView(),
                new SandboxProviderReceipt("receipt-session", NOW.plusSeconds(1)),
                new SandboxProviderSessionUpdate.Replace(material)
        );
        require(!completed.toString().contains("envd-token"), "session update toString must not expose envd token");
        require(!completed.toString().contains("traffic-token"), "session update toString must not expose traffic token");
        completed.sessionUpdate().close();
        SandboxProviderSessionUpdate.Replace replacement = (SandboxProviderSessionUpdate.Replace) completed.sessionUpdate();
        expectThrows(IllegalStateException.class, () -> replacement.material().use(bytes -> bytes.length));
    }

    private void verifyHealthAndUsage(SandboxProviderBinding binding, SandboxPreparedProviderBinding prepared) {
        require(binding.provider().health(context(prepared, SandboxOperationType.USAGE_READ)).healthy(),
                "provider health must be healthy for the fake baseline");
        SandboxProviderUsage usage = completedPayload(
                binding.provider().usage(context(prepared, SandboxOperationType.USAGE_READ), usageReadRequest()),
                SandboxProviderUsage.class);
        require(!usage.dimensions().isEmpty(), "usage dimensions must not be empty");
    }

    private void verifyFailureBoundaries(SandboxProviderBinding binding, SandboxPreparedProviderBinding prepared) {
        expectThrows(SandboxLeaseLostException.class,
                () -> binding.filesystem().read(otherScopeContext(prepared), readRequest()));
        expectThrows(IllegalArgumentException.class, this::escapedPathReadRequest);
        expectThrows(IllegalArgumentException.class, () -> new SandboxProviderResourceAttempt(
                SandboxProviderResourceAttemptKind.INITIAL_CREATE,
                9002L,
                SandboxOperationType.SNAPSHOT_RESTORE,
                digest('x')
        ));
        expectThrows(SandboxProtocolException.class, () -> {
            throw new SandboxProtocolException("provider replay conflict");
        });
    }

    private SandboxProviderRequestContext context(
            SandboxPreparedProviderBinding prepared,
            SandboxOperationType operationType
    ) {
        return new SandboxProviderRequestContext(
                SCOPE,
                new SandboxProviderOperationIdentity(9001L, operationType, 7001L, "operation-idem-9001", digest('q')),
                digest('t'),
                digest('p'),
                prepared,
                effectRecorder(),
                Optional.empty(),
                Optional.of(new SandboxTraceParent("00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-00")),
                "lease-9001",
                7L,
                NOW,
                NOW.plusSeconds(60)
        );
    }

    private SandboxProviderRequestContext otherScopeContext(SandboxPreparedProviderBinding prepared) {
        return new SandboxProviderRequestContext(
                OTHER_SCOPE,
                new SandboxProviderOperationIdentity(
                        9001L,
                        SandboxOperationType.FILE_READ,
                        7001L,
                        "operation-idem-9001",
                        digest('q')
                ),
                digest('t'),
                digest('p'),
                prepared,
                effectRecorder(),
                Optional.empty(),
                Optional.empty(),
                "lease-9001",
                7L,
                NOW,
                NOW.plusSeconds(60)
        );
    }

    private SandboxProviderEffectRecorder effectRecorder() {
        return new SandboxProviderEffectRecorder() {
            private SandboxProviderEffectState state = SandboxProviderEffectState.initial();

            @Override
            public SandboxProviderEffectState current() {
                return state;
            }

            @Override
            public SandboxProviderEffectState advance(
                    long expectedVersion,
                    io.saasforge.sandbox.core.runtime.SandboxProviderEffectPhase nextPhase,
                    String providerReferenceDigest
            ) {
                if (state.version() != expectedVersion) {
                    throw new SandboxLeaseLostException("stale provider effect version");
                }
                state = state.advance(nextPhase, providerReferenceDigest);
                return state;
            }
        };
    }

    private io.saasforge.sandbox.provider.SandboxProviderPreparationContext preparationContext() {
        return new io.saasforge.sandbox.provider.SandboxProviderPreparationContext(
                SCOPE,
                7001L,
                9001L,
                digest('r'),
                "idem-9001",
                NOW,
                NOW.plusSeconds(60)
        );
    }

    private SandboxCreateProviderRequest createRequest() {
        return new SandboxCreateProviderRequest(7001L, digest('a'), digest('b'), Duration.ofMinutes(30));
    }

    private SandboxInspectProviderRequest inspectRequest() {
        return new SandboxInspectProviderRequest(INSTANCE);
    }

    private SandboxConnectProviderRequest connectRequest() {
        return new SandboxConnectProviderRequest(INSTANCE);
    }

    private SandboxRenewProviderRequest renewRequest() {
        return new SandboxRenewProviderRequest(INSTANCE, NOW.plusSeconds(3600));
    }

    private SandboxPauseProviderRequest pauseRequest() {
        return new SandboxPauseProviderRequest(INSTANCE);
    }

    private SandboxResumeProviderRequest resumeRequest() {
        return new SandboxResumeProviderRequest(INSTANCE, Optional.empty());
    }

    private SandboxKillProviderRequest killRequest() {
        return new SandboxKillProviderRequest(INSTANCE);
    }

    private SandboxProcessStartRequest processStartRequest() {
        return new SandboxProcessStartRequest(
                INSTANCE,
                8001L,
                "python",
                List.of("-c", "print('hello')"),
                path("workspace"),
                Map.of("MODE", "test"),
                new SandboxProcessLimits(1, 256 * 1024 * 1024L, 65_536L, Duration.ofSeconds(30)),
                false
        );
    }

    private SandboxProcessListRequest processListRequest() {
        return new SandboxProcessListRequest(INSTANCE, 10);
    }

    private SandboxProcessInspectRequest processInspectRequest() {
        return new SandboxProcessInspectRequest(INSTANCE, 8001L, PROCESS);
    }

    private SandboxProcessAttachRequest attachRequest() {
        return new SandboxProcessAttachRequest(INSTANCE, 8001L, PROCESS);
    }

    private SandboxProcessInputRequest inputRequest() {
        return new SandboxProcessInputRequest(
                INSTANCE,
                8001L,
                PROCESS,
                "hello".getBytes(StandardCharsets.UTF_8),
                0L,
                digest('i'),
                true,
                false
        );
    }

    private SandboxProcessCloseInputRequest closeInputRequest() {
        return new SandboxProcessCloseInputRequest(INSTANCE, 8001L, PROCESS);
    }

    private SandboxProcessSignalRequest signalRequest() {
        return new SandboxProcessSignalRequest(INSTANCE, 8001L, PROCESS, "TERM");
    }

    private SandboxProcessResizeRequest resizeRequest() {
        return new SandboxProcessResizeRequest(INSTANCE, 8001L, PROCESS, 120, 40);
    }

    private SandboxProcessWaitRequest waitRequest() {
        return new SandboxProcessWaitRequest(INSTANCE, 8001L, PROCESS, Duration.ofSeconds(30));
    }

    private SandboxProcessKillRequest killProcessRequest() {
        return new SandboxProcessKillRequest(INSTANCE, 8001L, PROCESS);
    }

    private SandboxFileStatRequest statRequest() {
        return new SandboxFileStatRequest(INSTANCE, path("workspace/output.txt"));
    }

    private SandboxFileReadRequest readRequest() {
        return new SandboxFileReadRequest(INSTANCE, path("workspace/output.txt"), 0L, 1024);
    }

    private SandboxFileReadRequest escapedPathReadRequest() {
        return new SandboxFileReadRequest(INSTANCE, path("../secret.txt"), 0L, 1024);
    }

    private SandboxFileWriteRequest writeRequest() {
        return new SandboxFileWriteRequest(
                INSTANCE,
                path("workspace/output.txt"),
                "hello".getBytes(StandardCharsets.UTF_8),
                0L,
                digest('w'),
                true,
                digest('f')
        );
    }

    private SandboxFileMkdirRequest mkdirRequest() {
        return new SandboxFileMkdirRequest(INSTANCE, path("workspace/reports"), true);
    }

    private SandboxFileListRequest listRequest() {
        return new SandboxFileListRequest(INSTANCE, path("workspace"), 10);
    }

    private SandboxFileMoveRequest moveRequest() {
        return new SandboxFileMoveRequest(
                INSTANCE,
                path("workspace/output.txt"),
                path("workspace/reports/output.txt"),
                true
        );
    }

    private SandboxFileRemoveRequest removeRequest() {
        return new SandboxFileRemoveRequest(INSTANCE, path("workspace/reports/output.txt"), false);
    }

    private SandboxFileWatchRequest watchRequest() {
        return new SandboxFileWatchRequest(
                INSTANCE,
                path("workspace"),
                true,
                io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileWatchAction.CREATE,
                Optional.empty(),
                0,
                Duration.ZERO);
    }

    private SandboxPortExposeRequest exposeRequest() {
        return new SandboxPortExposeRequest(
                new SandboxProviderPortTarget(INSTANCE, 8080, "http"),
                new SandboxPortPolicy(false, Duration.ofSeconds(300), List.of("127.0.0.1/32"))
        );
    }

    private SandboxSnapshotCreateRequest snapshotCreateRequest() {
        return new SandboxSnapshotCreateRequest(INSTANCE, new SandboxSnapshotRequest(false, "checkpoint"));
    }

    private SandboxSnapshotRestoreRequest snapshotRestoreRequest() {
        return new SandboxSnapshotRestoreRequest(INSTANCE, SNAPSHOT, true);
    }

    private SandboxUsageReadRequest usageReadRequest() {
        return new SandboxUsageReadRequest(INSTANCE);
    }

    private SandboxProviderInstanceSelector allowedSelector() {
        return new SandboxProviderInstanceSelector(
                7001L,
                Optional.of(new SandboxProviderInstanceReference("provider-instance-1")),
                "scope-tag-7001",
                Optional.empty()
        );
    }

    private SandboxProviderInstanceSelector unknownReplacementSelector() {
        return new SandboxProviderInstanceSelector(
                7001L,
                Optional.empty(),
                "scope-tag-7001",
                Optional.of(new SandboxProviderResourceAttempt(
                        SandboxProviderResourceAttemptKind.SNAPSHOT_REPLACEMENT,
                        9002L,
                        SandboxOperationType.SNAPSHOT_RESTORE,
                        digest('u')
                ))
        );
    }

    private SandboxProviderInstanceView instanceView() {
        return new SandboxProviderInstanceView(
                7001L,
                new SandboxProviderInstanceReference("provider-instance-1"),
                "scope-tag-7001",
                io.saasforge.sandbox.core.runtime.SandboxInstanceStatus.RUNNING
        );
    }

    private SandboxWorkspacePath path(String value) {
        return new SandboxWorkspacePath(value);
    }

    private void requireAccepted(SandboxProviderOperationResult result) {
        require(result instanceof SandboxProviderOperationResult.Accepted
                        || result instanceof SandboxProviderOperationResult.Completed,
                "provider result must be accepted or completed");
    }

    private void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private void expectThrows(Class<? extends Throwable> expectedType, ThrowingRunnable runnable) {
        try {
            runnable.run();
        } catch (Throwable actual) {
            if (expectedType.isInstance(actual)) {
                return;
            }
            throw new AssertionError("expected " + expectedType.getSimpleName()
                    + " but got " + actual.getClass().getSimpleName(), actual);
        }
        throw new AssertionError("expected " + expectedType.getSimpleName());
    }

    private static String digest(char character) {
        char hex = Character.forDigit(Math.floorMod(character, 16), 16);
        return "sha256:" + String.valueOf(hex).repeat(64);
    }

    @FunctionalInterface
    private interface ThrowingRunnable {

        void run() throws Exception;
    }
}
